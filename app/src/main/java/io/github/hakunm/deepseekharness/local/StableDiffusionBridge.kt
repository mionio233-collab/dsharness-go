package io.github.hakunm.deepseekharness.local

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * stable-diffusion.cpp JNI 桥接（libdsh_sd.so，由 :sdnative 模块编译）。
 *
 * 生成在调用线程上同步执行（请放在 Dispatchers.IO）；同一时刻只跑一张图，
 * 已加载的模型会常驻以便连续出图，切换模型或内存紧张时用 [release] 释放。
 */
object StableDiffusionBridge {
    @Volatile private var loaded = false

    @Synchronized
    fun tryLoad(): Boolean {
        if (loaded) return true
        return runCatching { System.loadLibrary("dsh_sd"); loaded = true }.isSuccess
    }

    val available: Boolean get() = loaded || tryLoad()

    private external fun nativeGenerate(
        modelPath: String, prompt: String, negativePrompt: String,
        width: Int, height: Int, steps: Int, cfgScale: Float, seed: Long, threads: Int, sampler: Int,
        clipL: String?, clipG: String?, vae: String?,
    ): ByteArray

    private external fun nativeCancel()
    private external fun nativeRelease()
    private external fun nativeProgress(): IntArray

    fun cancel() { if (loaded) nativeCancel() }

    fun release() { if (loaded) nativeRelease() }

    /** 当前进度 (step, steps)；未在生成时为 (0, 0)。 */
    fun progress(): Pair<Int, Int> = if (loaded) nativeProgress().let { it[0] to it[1] } else 0 to 0

    /** 生成一张 PNG。失败或被取消时抛出异常。 */
    fun generatePng(
        modelPath: String,
        spec: LocalImageSpec,
        prompt: String,
        components: ImageComponents = ImageComponents(),
        seed: Long = System.nanoTime() and 0x7fffffff,
    ): ByteArray {
        check(available) { "本机生图引擎不可用：需要 arm64-v8a 设备" }
        require(prompt.isNotBlank()) { "图片描述不能为空" }
        // Free the resident chat model synchronously before the native SD allocation.
        ResidentInferenceSession.releaseNow()
        val raw = nativeGenerate(
            modelPath, prompt.trim(), spec.negativePrompt, spec.size, spec.size,
            spec.steps, spec.cfgScale, seed, LocalModel.defaultImageThreads(), spec.sampler,
            components.clipL, components.clipG, components.vae,
        )
        return encodePng(raw)
    }

    /** 原生返回：12 字节头（宽、高、通道数，小端 int32）+ 逐行像素。 */
    internal fun decodeHeader(raw: ByteArray): Triple<Int, Int, Int> {
        require(raw.size >= 12) { "生图结果为空" }
        val header = ByteBuffer.wrap(raw, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        val width = header.int; val height = header.int; val channels = header.int
        require(width in 1..4096 && height in 1..4096 && channels in 3..4 &&
            raw.size.toLong() == 12L + width.toLong() * height.toLong() * channels.toLong()) { "生图结果格式错误" }
        return Triple(width, height, channels)
    }

    private fun encodePng(raw: ByteArray): ByteArray {
        val (width, height, channels) = decodeHeader(raw)
        GeneratedImageValidation.requireNonBlank(raw, channels)
        val pixels = IntArray(width * height)
        for (i in pixels.indices) {
            val o = 12 + i * channels
            val r = raw[o].toInt() and 0xff
            val g = raw[o + 1].toInt() and 0xff
            val b = raw[o + 2].toInt() and 0xff
            val a = if (channels == 4) raw[o + 3].toInt() and 0xff else 0xff
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }
}
