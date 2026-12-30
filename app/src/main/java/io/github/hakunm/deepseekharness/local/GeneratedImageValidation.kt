package io.github.hakunm.deepseekharness.local

internal class BlankGeneratedImageException(message: String) : IllegalStateException(message)

internal object GeneratedImageValidation {
    fun requireNonBlank(raw: ByteArray, channels: Int) {
        val sum = DoubleArray(3)
        val squares = DoubleArray(3)
        var count = 0
        // Ignore alpha: opaque alpha must not make a uniform black RGB image pass.
        for (offset in 12 until raw.size step channels) {
            for (channel in 0..2) {
                val value = (raw[offset + channel].toInt() and 255).toDouble()
                sum[channel] += value; squares[channel] += value * value
            }
            count++
        }
        val variance = (0..2).sumOf { squares[it] / count - (sum[it] / count) * (sum[it] / count) } / 3
        if (count == 0 || variance < 0.5)
            throw BlankGeneratedImageException("生图结果为纯色空图，推理后端计算异常")
    }
}
