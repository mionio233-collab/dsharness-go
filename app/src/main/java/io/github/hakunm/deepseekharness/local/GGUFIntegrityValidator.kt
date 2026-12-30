package io.github.hakunm.deepseekharness.local

import java.io.File
import java.io.FileInputStream

/**
 * Mirrors iOS `GGUFIntegrityValidator`:
 * - Checks 4-byte GGUF magic header (`0x47 0x47 0x55 0x46` = `"GGUF"`).
 * - Validates HTTP 206 `Content-Range` headers (supporting both known totals and wildcard totals).
 */
object GGUFIntegrityValidator {
    private val GGUF_MAGIC = byteArrayOf(0x47, 0x47, 0x55, 0x46)
    private val contentRangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

    fun hasValidGGUFHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        return runCatching {
            val buf = ByteArray(4)
            FileInputStream(file).use { input ->
                var offset = 0
                while (offset < 4) {
                    val r = input.read(buf, offset, 4 - offset)
                    if (r < 0) return@runCatching false
                    offset += r
                }
            }
            buf.contentEquals(GGUF_MAGIC)
        }.getOrDefault(false)
    }

    data class ContentRangeParsed(
        val start: Long,
        val end: Long,
        val total: Long?,
    )

    fun parseContentRange(header: String?): ContentRangeParsed? {
        val raw = header?.trim().orEmpty()
        val match = contentRangeRegex.matchEntire(raw) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val totalRaw = match.groupValues[3]
        val total = if (totalRaw == "*") null else totalRaw.toLongOrNull() ?: return null
        if (end < start) return null
        if (total != null && end >= total) return null
        return ContentRangeParsed(start, end, total)
    }

    fun validateContentRange(
        header: String?,
        expectedStart: Long,
        expectedTotal: Long? = null,
    ): Boolean {
        val parsed = parseContentRange(header) ?: return false
        if (parsed.start != expectedStart) return false
        if (expectedTotal != null && parsed.total != null && parsed.total != expectedTotal) return false
        if (expectedTotal != null && parsed.end >= expectedTotal) return false
        return true
    }

    fun requireValidGgufFile(file: File, expectedBytes: Long? = null) {
        require(file.isFile) { "模型文件不存在：${file.name}" }
        if (expectedBytes != null && expectedBytes > 0L) {
            require(file.length() == expectedBytes) {
                "模型文件大小不匹配（实际 ${file.length()} / 预期 $expectedBytes）"
            }
        }
        require(hasValidGGUFHeader(file)) {
            "无效的 GGUF 模型文件（文件头损坏或并非标准 GGUF 格式）"
        }
    }
}
