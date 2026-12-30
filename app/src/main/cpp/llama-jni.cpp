#include <jni.h>
#include <android/log.h>

#include <chrono>
#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <memory>
#include "mtmd.h"
#include "mtmd-helper.h"
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"
#include "prefix-cache.h"
#include "ggml-backend.h"

#define TAG "DshLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

using Cancellation = std::atomic<bool>;
bool aborted(void * data) { return static_cast<Cancellation *>(data)->load(); }
bool loading(float, void * data) { return !aborted(data); }
bool evaluating(ggml_tensor *, bool ask, void * data) { return ask || !aborted(data); }
using Bitmap = std::unique_ptr<mtmd_bitmap, decltype(&mtmd_bitmap_free)>;
struct Session {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    Cancellation * cancellation = nullptr;
    mtmd_context * vision = nullptr;
    std::vector<Bitmap> images;
    std::vector<llama_token> cached_tokens;
    int32_t cache_read = 0;
    std::string backend = "CPU", fallback;
    int gpu_layers = 0;
    int32_t input_tokens = -1;
    std::chrono::steady_clock::time_point prompt_start{}, generation_start{}, generation_end{};
    bool prompt_ready = false;
    bool generation_done = false;
    int32_t output_tokens = 0;
    ~Session() {
        images.clear();
        if (vision) mtmd_free(vision);
        if (ctx) llama_free(ctx);
        if (model) llama_model_free(model);
    }
};

std::once_flag g_backend_once;
thread_local int offloaded_layers = 0;
thread_local std::string load_errors;

void log_callback(ggml_log_level level, const char * text, void *) {
    if (!text) return;
    if (const char * p = std::strstr(text, "offloaded ")) std::sscanf(p, "offloaded %d/", &offloaded_layers);
    if (level >= GGML_LOG_LEVEL_ERROR) {
        load_errors += text;
        if (load_errors.size() > 4096) load_errors.erase(0, load_errors.size() - 4096);
    }
    if (level >= GGML_LOG_LEVEL_WARN) {
        __android_log_print(level >= GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN, TAG, "%s", text);
    }
}

void throw_java(JNIEnv * env, const char * cls, const std::string & msg) {
    jclass ex = env->FindClass(cls);
    if (ex != nullptr) env->ThrowNew(ex, msg.c_str());
}

std::string to_std(JNIEnv * env, jstring s) {
    if (!s) return {};
    // JNI GetStringUTFChars returns modified UTF-8, which corrupts emoji/non-BMP prompts.
    const jchar * chars = env->GetStringChars(s, nullptr);
    if (!chars) return {};
    const jsize length = env->GetStringLength(s);
    std::string out;
    for (jsize i = 0; i < length; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < length && chars[i + 1] >= 0xDC00 && chars[i + 1] <= 0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) << 10) + (chars[++i] - 0xDC00);
        } else if (cp >= 0xD800 && cp <= 0xDFFF) cp = 0xFFFD;
        if (cp < 0x80) out.push_back(static_cast<char>(cp));
        else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 63)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 63)));
            out.push_back(static_cast<char>(0x80 | (cp & 63)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 63)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 63)));
            out.push_back(static_cast<char>(0x80 | (cp & 63)));
        }
    }
    env->ReleaseStringChars(s, chars);
    return out;
}

// Length of the longest prefix of buf that holds only complete UTF-8 sequences.
size_t complete_utf8_prefix(const std::string & buf) {
    size_t i = buf.size();
    size_t back = 0;
    while (i > 0 && back < 4) {
        auto c = static_cast<unsigned char>(buf[i - 1]);
        if ((c & 0xC0) != 0x80) {
            size_t need = (c & 0x80) == 0 ? 1 : (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : (c & 0xF8) == 0xF0 ? 4 : 1;
            return (back + 1 >= need) ? buf.size() : i - 1;
        }
        --i;
        ++back;
    }
    return buf.size();
}

// NewStringUTF expects modified UTF-8 and rejects 4-byte sequences, so decode to UTF-16 here.
jstring utf8_to_jstring(JNIEnv * env, const std::string & s) {
    std::vector<jchar> out;
    out.reserve(s.size());
    size_t i = 0;
    while (i < s.size()) {
        auto c = static_cast<unsigned char>(s[i]);
        uint32_t cp;
        size_t len;
        if (c < 0x80) { cp = c; len = 1; }
        else if ((c & 0xE0) == 0xC0) { cp = c & 0x1F; len = 2; }
        else if ((c & 0xF0) == 0xE0) { cp = c & 0x0F; len = 3; }
        else if ((c & 0xF8) == 0xF0) { cp = c & 0x07; len = 4; }
        else { out.push_back(0xFFFD); ++i; continue; }
        if (i + len > s.size()) { out.push_back(0xFFFD); break; }
        bool ok = true;
        for (size_t k = 1; k < len; ++k) {
            auto cc = static_cast<unsigned char>(s[i + k]);
            if ((cc & 0xC0) != 0x80) { ok = false; break; }
            cp = (cp << 6) | (cc & 0x3F);
        }
        if (!ok) { out.push_back(0xFFFD); ++i; continue; }
        if (cp >= 0x10000) {
            cp -= 0x10000;
            out.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(static_cast<jchar>(cp));
        }
        i += len;
    }
    return env->NewString(out.data(), static_cast<jsize>(out.size()));
}

std::string token_to_piece(const llama_vocab * vocab, llama_token id) {
    const char * raw_token = vocab ? llama_vocab_get_text(vocab, id) : nullptr;
    const std::string token = raw_token ? raw_token : "";
    const bool reasoning_marker = token == "<think>" || token == "</think>" || token == "<|channel>" || token == "<channel|>";
    std::string piece(64, '\0');
    int32_t n = llama_token_to_piece(vocab, id, piece.data(), static_cast<int32_t>(piece.size()), 0, reasoning_marker);
    if (n < 0) {
        piece.resize(static_cast<size_t>(-n));
        n = llama_token_to_piece(vocab, id, piece.data(), static_cast<int32_t>(piece.size()), 0, reasoning_marker);
    }
    piece.resize(n > 0 ? static_cast<size_t>(n) : 0);
    return piece;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_createCancellation(JNIEnv *, jobject) {
    return reinterpret_cast<jlong>(new (std::nothrow) Cancellation(false));
}
extern "C" JNIEXPORT void JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_cancelInference(JNIEnv *, jobject, jlong handle) {
    if (handle) reinterpret_cast<Cancellation *>(handle)->store(true);
}
extern "C" JNIEXPORT void JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_freeCancellation(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Cancellation *>(handle);
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_loadModel(
        JNIEnv * env, jobject, jstring jpath, jint n_ctx, jint n_threads, jlong cancellation, jboolean cpu_only) try {
    if (!cancellation) {
        throw_java(env, "java/lang/IllegalArgumentException", "Missing cancellation handle");
        return 0;
    }
    auto session = std::make_unique<Session>();
    load_errors.clear();
    offloaded_layers = 0;
    std::call_once(g_backend_once, [] {
        llama_log_set(log_callback, nullptr);
        llama_backend_init();
    });

    const std::string path = to_std(env, jpath);

    llama_model_params mparams = llama_model_default_params();
    ggml_backend_dev_t gpu = nullptr;
    if (!cpu_only) for (size_t i = 0; i < ggml_backend_dev_count(); ++i) {
        auto dev = ggml_backend_dev_get(i);
        if (ggml_backend_dev_type(dev) == GGML_BACKEND_DEVICE_TYPE_GPU) { gpu = dev; break; }
    }
    ggml_backend_dev_t devices[] = {gpu, nullptr};
    mparams.devices = devices; // Explicit empty list also prevents accidental CPU-mode offload.
    mparams.n_gpu_layers = gpu ? 42 : 0;
    session->fallback = cpu_only ? "CPU selected / startup protection" : gpu ? "" : "No usable GPU backend device";
    mparams.progress_callback = loading;
    mparams.progress_callback_user_data = reinterpret_cast<void *>(cancellation);

    llama_model * model = nullptr;
    for (int layers : (gpu ? std::vector<int>{42, 32, 16, 8, 4, 0} : std::vector<int>{0})) {
        if (aborted(reinterpret_cast<void *>(cancellation))) break;
        mparams.n_gpu_layers = layers;
        devices[0] = layers ? gpu : nullptr;
        offloaded_layers = 0;
        model = llama_model_load_from_file(path.c_str(), mparams);
        if (model) { session->gpu_layers = layers; break; }
        session->fallback += "Model load failed at " + std::to_string(layers) + " GPU layers; ";
        LOGE("%s", session->fallback.c_str());
    }
    if (model == nullptr) {
        throw_java(env, "java/lang/IllegalStateException", "Failed to load GGUF model: " + path + "\n" + session->fallback + load_errors);
        return 0;
    }

    session->model = model;
    const int threads = std::max(1, static_cast<int>(n_threads));
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(std::max(512, static_cast<int>(n_ctx)));
    cparams.n_batch = std::min<uint32_t>(cparams.n_ctx, 512);
    cparams.n_ubatch = cparams.n_batch;
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    cparams.no_perf = true;
    cparams.abort_callback = aborted;
    cparams.abort_callback_data = reinterpret_cast<void *>(cancellation);

    llama_context * ctx = llama_init_from_model(model, cparams);
    while (!ctx && session->gpu_layers > 0 && !aborted(reinterpret_cast<void *>(cancellation))) {
        session->fallback += "Context allocation failed at " + std::to_string(session->gpu_layers) + " GPU layers; ";
        llama_model_free(session->model);
        session->model = nullptr;
        session->gpu_layers = session->gpu_layers > 16 ? 16 : session->gpu_layers > 8 ? 8 : session->gpu_layers > 4 ? 4 : 0;
        mparams.n_gpu_layers = session->gpu_layers;
        devices[0] = session->gpu_layers ? gpu : nullptr;
        offloaded_layers = 0;
        model = llama_model_load_from_file(path.c_str(), mparams);
        session->model = model;
        if (model) ctx = llama_init_from_model(model, cparams);
    }
    if (ctx == nullptr) {
        throw_java(env, "java/lang/IllegalStateException", "Failed to create context: " + session->fallback + load_errors);
        return 0;
    }

    LOGI("model loaded: layers=%d offloaded=%d n_ctx=%u threads=%d", llama_model_n_layer(model), offloaded_layers, llama_n_ctx(ctx), threads);
    session->ctx = ctx;
    if (offloaded_layers > 0) session->backend = std::string(ggml_backend_dev_name(gpu)) + " + CPU (" + std::to_string(offloaded_layers) + " layers offloaded)";
    else if (session->gpu_layers > 0) session->fallback += "Model reports no offloaded layers; CPU execution";
    if (!session->fallback.empty() && !load_errors.empty()) session->fallback += "\n" + load_errors;
    session->cancellation = reinterpret_cast<Cancellation *>(cancellation);
    return reinterpret_cast<jlong>(session.release());
} catch (const std::exception & e) {
    throw_java(env, "java/lang/IllegalStateException", e.what());
    return 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_backendInfo(JNIEnv * env, jobject, jlong ptr) {
    auto * s = reinterpret_cast<Session *>(ptr);
    if (!s) return utf8_to_jstring(env, "");
    return utf8_to_jstring(env, s->backend + "\n" + s->fallback);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_beginRequest(JNIEnv *, jobject, jlong ptr, jboolean clear) {
    auto * s = reinterpret_cast<Session *>(ptr);
    if (!s || !s->ctx) return;
    if (s->cancellation) s->cancellation->store(false);
    s->images.clear();
    s->input_tokens = -1;
    s->output_tokens = s->cache_read = 0;
    s->prompt_ready = s->generation_done = false;
    if (clear) {
        s->cached_tokens.clear();
        llama_memory_clear(llama_get_memory(s->ctx), true);
    }
}

extern "C" JNIEXPORT jintArray JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_tokenCounts(JNIEnv * env, jobject, jlong ptr) {
    auto * s = reinterpret_cast<Session *>(ptr);
    jint values[] = {s && s->prompt_ready ? s->input_tokens : -1, s ? s->output_tokens : 0, s ? s->cache_read : 0};
    jintArray result = env->NewIntArray(3);
    if (result) env->SetIntArrayRegion(result, 0, 3, values);
    return result;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_timings(JNIEnv * env, jobject, jlong ptr) {
    auto * s = reinterpret_cast<Session *>(ptr);
    auto ms = [](auto duration) { return std::chrono::duration_cast<std::chrono::milliseconds>(duration).count(); };
    jlong values[] = {s && s->prompt_ready ? ms(s->generation_start - s->prompt_start) : 0,
        s && s->prompt_ready ? ms((s->generation_done ? s->generation_end : std::chrono::steady_clock::now()) - s->generation_start) : 0};
    auto result = env->NewLongArray(2);
    if (result) env->SetLongArrayRegion(result, 0, 2, values);
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_freeModel(JNIEnv *, jobject, jlong ptr) {
    auto * s = reinterpret_cast<Session *>(ptr);
    if (s == nullptr) return;
    delete s;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_loadProjector(
        JNIEnv * env, jobject, jlong ptr, jstring path, jint threads) try {
    auto * s = reinterpret_cast<Session *>(ptr);
    if (!s || !s->ctx || s->vision) {
        throw_java(env, "java/lang/IllegalStateException", "Invalid session or projector already loaded");
        return;
    }
    auto params = mtmd_context_params_default();
    params.use_gpu = false;
    params.n_threads = std::max(1, static_cast<int>(threads));
    params.warmup = false;
    params.progress_callback = loading;
    params.progress_callback_user_data = s->cancellation;
    params.cb_eval = evaluating;
    params.cb_eval_user_data = s->cancellation;
    mtmd_helper_log_set(log_callback, nullptr);
    s->vision = mtmd_init_from_file(to_std(env, path).c_str(), s->model, params);
    if (!s->vision || !mtmd_support_vision(s->vision)) {
        if (s->vision) {
            mtmd_free(s->vision);
            s->vision = nullptr;
        }
        throw_java(env, "java/lang/IllegalStateException", "Cannot load vision projector: check matching Gemma 4 variant, file integrity and available RAM.");
    }
} catch (const std::exception & e) {
    throw_java(env, "java/lang/IllegalStateException", e.what());
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_addImage(
        JNIEnv * env, jobject, jlong ptr, jbyteArray rgb, jint width, jint height) try {
    auto * s = reinterpret_cast<Session *>(ptr);
    if (!s || !s->vision || width <= 0 || height <= 0 || width > 1536 || height > 1536 ||
        env->GetArrayLength(rgb) != static_cast<jlong>(width) * height * 3) {
        throw_java(env, "java/lang/IllegalArgumentException", "Invalid RGB image or missing projector");
        return;
    }
    std::vector<unsigned char> bytes(static_cast<size_t>(width) * height * 3);
    env->GetByteArrayRegion(rgb, 0, static_cast<jsize>(bytes.size()), reinterpret_cast<jbyte *>(bytes.data()));
    if (env->ExceptionCheck()) return;
    Bitmap image(mtmd_bitmap_init(width, height, bytes.data()), mtmd_bitmap_free);
    if (!image) { throw_java(env, "java/lang/IllegalStateException", "Cannot allocate image bitmap"); return; }
    s->images.push_back(std::move(image));
} catch (const std::exception & e) {
    throw_java(env, "java/lang/IllegalStateException", e.what());
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_hakunm_deepseekharness_local_LlamaCppBridge_doCompletion(
        JNIEnv * env, jobject, jlong ptr, jstring jprompt, jint max_tokens, jfloat temperature, jobject callback) try {
    auto * s = reinterpret_cast<Session *>(ptr);
    if (s == nullptr || s->ctx == nullptr) {
        throw_java(env, "java/lang/IllegalStateException", "Model context is not loaded");
        return nullptr;
    }

    if (callback == nullptr) {
        throw_java(env, "java/lang/IllegalArgumentException", "Token callback must not be null");
        return nullptr;
    }

    jclass cb_cls = env->GetObjectClass(callback);
    jmethodID on_token = cb_cls ? env->GetMethodID(cb_cls, "onToken", "(Ljava/lang/String;)Z") : nullptr;
    if (cb_cls) env->DeleteLocalRef(cb_cls);
    if (on_token == nullptr) return nullptr;

    const llama_vocab * vocab = llama_model_get_vocab(s->model);
    const std::string prompt = to_std(env, jprompt);

    s->prompt_start = std::chrono::steady_clock::now();
    int32_t n_prompt = 0;
    const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(s->ctx));
    const int32_t n_batch = static_cast<int32_t>(llama_n_batch(s->ctx));
    if (!s->images.empty()) {
        s->cached_tokens.clear();
        llama_memory_clear(llama_get_memory(s->ctx), true);
        std::unique_ptr<mtmd_input_chunks, decltype(&mtmd_input_chunks_free)>
            chunks(mtmd_input_chunks_init(), mtmd_input_chunks_free);
        std::vector<const mtmd_bitmap *> bitmaps;
        for (const auto & image : s->images) bitmaps.push_back(image.get());
        // Templates already contain BOS. Do not insert another special token.
        mtmd_input_text input{prompt.c_str(), prompt.size(), false, true};
        if (mtmd_tokenize(s->vision, chunks.get(), &input, bitmaps.data(), bitmaps.size()) != 0) {
            throw_java(env, "java/lang/IllegalStateException", "Image preprocessing/tokenization failed; check image and projector pairing");
            return nullptr;
        }
        if (mtmd_helper_get_n_tokens(chunks.get()) >= static_cast<size_t>(n_ctx - 4)) {
            throw_java(env, "java/lang/IllegalStateException", "Images and text exceed context. Reduce images/history or increase model context in settings.");
            return nullptr;
        }
        s->input_tokens = static_cast<int32_t>(mtmd_helper_get_n_tokens(chunks.get()));
        llama_pos past = 0;
        const size_t count = mtmd_input_chunks_size(chunks.get());
        for (size_t i = 0; i < count; ++i) {
            if (aborted(s->cancellation)) return utf8_to_jstring(env, "");
            if (mtmd_helper_eval_chunk_single(s->vision, s->ctx, mtmd_input_chunks_get(chunks.get(), i),
                    past, 0, n_batch, i + 1 == count, &past) != 0) {
                throw_java(env, "java/lang/IllegalStateException", "Vision evaluation failed (cancelled, incompatible projector, or insufficient memory)");
                return nullptr;
            }
        }
        n_prompt = past;
        s->images.clear();
    } else {
        n_prompt = -llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
        std::vector<llama_token> tokens(static_cast<size_t>(std::max(n_prompt, 0)));
        if (n_prompt <= 0 || llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(), n_prompt, true, true) < 0) {
            throw_java(env, "java/lang/IllegalStateException", "Failed to tokenize prompt");
            return nullptr;
        }
        const llama_token bos = llama_vocab_bos(vocab);
        if (tokens.size() >= 2 && tokens[0] == bos && tokens[1] == bos) tokens.erase(tokens.begin());
        n_prompt = static_cast<int32_t>(tokens.size());
        s->input_tokens = n_prompt;
        if (n_prompt >= n_ctx - 4) {
            throw_java(env, "java/lang/IllegalStateException", "Prompt exceeds context; shorten history or increase context in settings.");
            return nullptr;
        }
        size_t shared = reusable_prefix(s->cached_tokens, tokens);
        auto memory = llama_get_memory(s->ctx);
        if (llama_memory_seq_pos_min(memory, 0) != 0 ||
            !llama_memory_seq_rm(memory, 0, static_cast<llama_pos>(shared), -1)) shared = 0;
        if (!shared) llama_memory_clear(memory, true);
        s->cached_tokens.resize(shared);
        s->cache_read = static_cast<int32_t>(shared);
        for (int32_t i = static_cast<int32_t>(shared); i < n_prompt; i += n_batch) {
            if (aborted(s->cancellation)) return utf8_to_jstring(env, "");
            const int32_t n = std::min(n_batch, n_prompt - i);
            if (llama_decode(s->ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) {
                throw_java(env, "java/lang/IllegalStateException", "llama_decode failed on prompt");
                return nullptr;
            }
            s->cached_tokens.insert(s->cached_tokens.end(), tokens.begin() + i, tokens.begin() + i + n);
        }
    }

    s->generation_start = std::chrono::steady_clock::now();
    s->prompt_ready = true;
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
    auto * smpl = sampler.get();
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    const int32_t limit = std::min<int32_t>(std::max<int32_t>(max_tokens, 1), n_ctx - n_prompt);
    std::string result;
    std::string pending;
    bool failed = false;

    s->output_tokens = 0;
    for (int32_t n = 0; n < limit; ++n) {
        if (aborted(s->cancellation)) break;
        llama_token id = llama_sampler_sample(smpl, s->ctx, -1);
        if (llama_vocab_is_eog(vocab, id)) break;
        ++s->output_tokens;

        pending += token_to_piece(vocab, id);
        const size_t ready = complete_utf8_prefix(pending);
        if (ready > 0) {
            const std::string chunk = pending.substr(0, ready);
            pending.erase(0, ready);
            result += chunk;
            jstring jchunk = utf8_to_jstring(env, chunk);
            const jboolean keep_going = env->CallBooleanMethod(callback, on_token, jchunk);
            env->DeleteLocalRef(jchunk);
            if (env->ExceptionCheck()) { failed = true; break; }
            if (!keep_going) break;
        }

        if (llama_decode(s->ctx, llama_batch_get_one(&id, 1)) != 0) {
            throw_java(env, "java/lang/IllegalStateException", "llama_decode failed during generation");
            failed = true;
            break;
        }
        // Only decoded tokens belong to the KV cursor. Callback stop leaves id uncommitted.
        if (!s->cached_tokens.empty()) s->cached_tokens.push_back(id);
    }

    s->generation_end = std::chrono::steady_clock::now();
    s->generation_done = true;
    if (failed) return nullptr;
    result += pending;
    return utf8_to_jstring(env, result);
} catch (const std::exception & e) {
    throw_java(env, "java/lang/IllegalStateException", e.what());
    return nullptr;
}
