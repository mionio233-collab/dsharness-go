package io.github.hakunm.deepseekharness.local

/**
 * llama.cpp JNI 桥接。
 *
 * 原生实现位于 app/src/main/cpp/llama-jni.cpp，由 Gradle externalNativeBuild
 * 从内置的 llama.cpp 源码（tag b11609）编译为 libdsh_llama.so 并打包进 APK。
 * .so 位于只读的 nativeLibraryDir，不受 targetSdk 29+ 的 W^X 限制。
 *
 * 若当前设备 ABI 没有对应的 .so（仅编译 arm64-v8a），[tryLoad] 返回 false，
 * 业务层通过 [LlamaCppUnavailableException] 显示友好提示。
 */
object LlamaCppBridge {

    /** 当 llama.cpp native library 未能加载时抛出。 */
    class LlamaCppUnavailableException : Exception(
        "llama.cpp native library is not available on this device ABI (arm64-v8a required)."
    )

    /** 流式 token 回调。返回 false 可提前停止生成。 */
    fun interface TokenCallback {
        fun onToken(token: String): Boolean
    }

    @Volatile
    private var loaded = false

    /**
     * 尝试加载 libdsh_llama.so。
     * @return true 表示加载成功，false 表示当前 ABI 无此库或加载失败。
     */
    @Synchronized
    fun tryLoad(): Boolean {
        if (loaded) return true
        return runCatching {
            System.loadLibrary("dsh_llama")
            loaded = true
        }.isSuccess
    }

    /** 原生库是否已成功加载。 */
    val available: Boolean get() = loaded || tryLoad()

    /**
     * 加载模型并创建推理上下文。失败时抛出 IllegalStateException。
     * @param path        GGUF 文件的绝对路径
     * @param contextSize 上下文窗口大小（tokens，最小 512）
     * @param nThreads    CPU 推理线程数
     * @return 会话指针（非零）
     */
    external fun createCancellation(): Long
    external fun cancelInference(handle: Long)
    external fun freeCancellation(handle: Long)
    external fun loadModel(path: String, contextSize: Int, nThreads: Int, cancellation: Long, cpuOnly: Boolean = false): Long
    external fun beginRequest(ctxPtr: Long, clear: Boolean)
    external fun backendInfo(ctxPtr: Long): String
    external fun loadProjector(ctxPtr: Long, path: String, nThreads: Int)
    external fun addImage(ctxPtr: Long, rgb: ByteArray, width: Int, height: Int)

    /** 释放 [loadModel] 返回的会话。 */
    external fun tokenCounts(ctxPtr: Long): IntArray
    /** Monotonic prompt and generation wall time, sampled only on the inference thread. */
    external fun timings(ctxPtr: Long): LongArray
    external fun freeModel(ctxPtr: Long)

    /**
     * 流式文本补全。复用已匹配的文本 KV 前缀；图片请求重新预填充。
     * @param maxTokens   最大生成 token 数（会被剩余上下文截断）
     * @param temperature 采样温度，<= 0 时使用贪心解码
     * @param callback    每个完整 UTF-8 片段触发一次，在调用线程上同步执行
     * @return 完整的生成文本
     */
    external fun doCompletion(
        ctxPtr: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        callback: TokenCallback,
    ): String
}
