#ifndef DSH_INFERENCE_CAPI_H
#define DSH_INFERENCE_CAPI_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Platform-independent C-ABI bridge contract for DSHarness Go on-device AI.
 *
 * Android calls through a thin JNI wrapper (llama-jni.cpp / sd-jni.cpp),
 * while the upcoming iOS client calls directly via Swift C-Interop with
 * GGML_METAL=ON and Jetsam memory limits enforced.
 */
typedef struct dsh_llm_session dsh_llm_session_t;

typedef struct {
    const char * model_path;
    const char * mmproj_path;
    int32_t context_size;
    int32_t n_threads;
    int32_t max_gpu_layers;
    bool cpu_only;
} dsh_llm_load_params_t;

typedef struct {
    int32_t input_tokens;
    int32_t output_tokens;
    int32_t cache_read_tokens;
    int32_t offloaded_gpu_layers;
    double prompt_eval_ms;
    double generation_ms;
} dsh_llm_metrics_t;

typedef bool (*dsh_token_callback_t)(const char * utf8_chunk, size_t len, void * user_data);

dsh_llm_session_t * dsh_llm_open(const dsh_llm_load_params_t * params, char * err_buf, size_t err_len);
void dsh_llm_cancel(dsh_llm_session_t * session);
void dsh_llm_close(dsh_llm_session_t * session);
int32_t dsh_llm_generate(
    dsh_llm_session_t * session,
    const char * prompt_utf8,
    int32_t max_tokens,
    float temperature,
    dsh_token_callback_t callback,
    void * user_data,
    dsh_llm_metrics_t * out_metrics
);

#ifdef __cplusplus
}
#endif

#endif /* DSH_INFERENCE_CAPI_H */
