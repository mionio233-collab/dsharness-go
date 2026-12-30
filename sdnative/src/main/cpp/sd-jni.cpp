// JNI bridge for on-device image generation with stable-diffusion.cpp.
// Kotlin side: io.github.hakunm.deepseekharness.local.StableDiffusionBridge
#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <cmath>
#include <cstring>
#include <mutex>
#include <string>

#include "stable-diffusion.h"

#define TAG "DshSd"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;                 // one generation at a time; guards the cached context
sd_ctx_t * g_ctx = nullptr;
std::string g_model_path;
std::string g_clip_l, g_clip_g, g_vae;
int g_threads = 0;
std::atomic<sd_ctx_t *> g_running{nullptr};
std::atomic<int> g_step{0};
std::atomic<int> g_steps{0};
std::string g_last_error;           // written under g_mutex by the log callback during generation

void log_cb(sd_log_level_t level, const char * text, void *) {
    if (level >= SD_LOG_WARN) {
        LOGE("%s", text);
        if (level == SD_LOG_ERROR) g_last_error = text;
    } else if (level >= SD_LOG_INFO) {
        LOGI("%s", text);
    }
}

void progress_cb(int step, int steps, float, void *) {
    g_step.store(step);
    g_steps.store(steps);
}

void free_ctx() {
    if (g_ctx) free_sd_ctx(g_ctx);
    g_ctx = nullptr;
    g_model_path.clear();
    g_clip_l.clear();
    g_clip_g.clear();
    g_vae.clear();
}

std::string jstring_to_std(JNIEnv * env, jstring value) {
    if (!value) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

void throw_runtime(JNIEnv * env, const std::string & message) {
    jclass cls = env->FindClass("java/lang/RuntimeException");
    if (cls) env->ThrowNew(cls, message.c_str());
}

}  // namespace

extern "C" JNIEXPORT jbyteArray JNICALL
Java_io_github_hakunm_deepseekharness_local_StableDiffusionBridge_nativeGenerate(
        JNIEnv * env, jobject, jstring jmodel, jstring jprompt, jstring jnegative,
        jint width, jint height, jint steps, jfloat cfg, jlong seed, jint threads, jint sampler,
        jstring jclip_l, jstring jclip_g, jstring jvae) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::string model = jstring_to_std(env, jmodel);
    std::string prompt = jstring_to_std(env, jprompt);
    std::string negative = jstring_to_std(env, jnegative);
    std::string clip_l = jstring_to_std(env, jclip_l);
    std::string clip_g = jstring_to_std(env, jclip_g);
    std::string vae = jstring_to_std(env, jvae);
    g_last_error.clear();
    sd_set_log_callback(log_cb, nullptr);
    sd_set_progress_callback(progress_cb, nullptr);

    if (!g_ctx || g_model_path != model || g_clip_l != clip_l || g_clip_g != clip_g ||
        g_vae != vae || g_threads != threads) {
        free_ctx();
        sd_ctx_params_t params;
        sd_ctx_params_init(&params);
        const bool split = !clip_l.empty() || !clip_g.empty() || !vae.empty();
        if (split) {
            // SDXL-style bundle: diffusion model + CLIP-L / CLIP-G / VAE files.
            params.model_path = nullptr;
            params.diffusion_model_path = model.c_str();
            params.clip_l_path = clip_l.empty() ? nullptr : clip_l.c_str();
            params.clip_g_path = clip_g.empty() ? nullptr : clip_g.c_str();
            params.vae_path = vae.empty() ? nullptr : vae.c_str();
        } else {
            params.model_path = model.c_str();
        }
        params.n_threads = threads > 0 ? threads : sd_get_num_physical_cores();
        // Weights are read from the mapped file instead of a second heap copy.
        params.enable_mmap = true;
        params.rng_type = CPU_RNG;
        LOGI("loading %s with %d threads", model.c_str(), params.n_threads);
        g_ctx = new_sd_ctx(&params);
        if (!g_ctx) {
            throw_runtime(env, "无法加载生图模型：" + (g_last_error.empty() ? model : g_last_error));
            return nullptr;
        }
        g_model_path = model;
        g_clip_l = clip_l;
        g_clip_g = clip_g;
        g_vae = vae;
        g_threads = threads;
    }

    sd_img_gen_params_t gen;
    sd_img_gen_params_init(&gen);
    gen.prompt = prompt.c_str();
    gen.negative_prompt = negative.c_str();
    gen.width = width;
    gen.height = height;
    gen.seed = seed;
    gen.batch_count = 1;
    gen.sample_params.sample_steps = steps;
    gen.sample_params.guidance.txt_cfg = cfg;
    if (sampler >= 0 && sampler < SAMPLE_METHOD_COUNT) {
        gen.sample_params.sample_method = static_cast<sample_method_t>(sampler);
    }
    // Tiled VAE decode keeps the peak memory of the final decode low on phones.
    gen.vae_tiling_params.enabled = true;

    g_step.store(0);
    g_steps.store(steps);
    sd_cancel_generation(g_ctx, SD_CANCEL_RESET);
    g_running.store(g_ctx);
    sd_image_t * images = nullptr;
    int count = 0;
    bool ok = generate_image(g_ctx, &gen, &images, &count);
    g_running.store(nullptr);

    if (!ok || !images || count < 1 || !images[0].data) {
        if (images) free_sd_images(images, count);
        throw_runtime(env, g_last_error.empty() ? std::string("图片生成失败或已取消") : g_last_error);
        return nullptr;
    }
    const sd_image_t & image = images[0];
    const jsize size = static_cast<jsize>(image.width * image.height * image.channel);
    // Header: width, height, channels (little-endian int32), followed by raw pixels.
    jbyteArray result = env->NewByteArray(size + 12);
    if (result) {
        int32_t header[3] = {static_cast<int32_t>(image.width), static_cast<int32_t>(image.height),
                             static_cast<int32_t>(image.channel)};
        env->SetByteArrayRegion(result, 0, 12, reinterpret_cast<const jbyte *>(header));
        env->SetByteArrayRegion(result, 12, size, reinterpret_cast<const jbyte *>(image.data));
    }
    free_sd_images(images, count);
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_hakunm_deepseekharness_local_StableDiffusionBridge_nativeCancel(JNIEnv *, jobject) {
    if (sd_ctx_t * ctx = g_running.load()) sd_cancel_generation(ctx, SD_CANCEL_ALL);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_hakunm_deepseekharness_local_StableDiffusionBridge_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    free_ctx();
}

extern "C" JNIEXPORT jintArray JNICALL
Java_io_github_hakunm_deepseekharness_local_StableDiffusionBridge_nativeProgress(JNIEnv * env, jobject) {
    jint values[2] = {g_step.load(), g_steps.load()};
    jintArray result = env->NewIntArray(2);
    if (result) env->SetIntArrayRegion(result, 0, 2, values);
    return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_hakunm_deepseekharness_local_StableDiffusionBridge_nativeSystemInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF(sd_get_system_info());
}
