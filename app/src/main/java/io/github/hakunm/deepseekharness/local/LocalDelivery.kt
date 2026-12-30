package io.github.hakunm.deepseekharness.local

import java.io.File
import java.net.URLConnection
import java.util.UUID

/** Canonical containment is checked both when recording and when opening a delivery. */
fun deliveryFile(root: File, path: String): File? = runCatching {
    val base = root.canonicalFile
    File(base, path).canonicalFile.takeIf { it.isFile && it.path.startsWith(base.path + File.separator) }
}.getOrNull()

fun deliveryAttachment(root: File, path: String): LocalAttachment? = deliveryFile(root, path)?.let {
    LocalAttachment(UUID.randomUUID().toString(), it.name, deliveryMime(it), it.length(), it.path,
        workspacePath = root.canonicalPath)
}

fun deliveryMime(file: File): String = when (file.extension.lowercase()) {
    "html", "htm" -> "text/html"
    "css", "scss" -> "text/css"
    "js", "mjs", "cjs" -> "application/javascript"
    "md", "markdown" -> "text/markdown"
    "json" -> "application/json"
    "svg" -> "image/svg+xml"
    "pdf" -> "application/pdf"
    "csv" -> "text/csv"
    "tsv" -> "text/tab-separated-values"
    "doc", "wps" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "odt" -> "application/vnd.oasis.opendocument.text"
    "ppt", "dps" -> "application/vnd.ms-powerpoint"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    "odp" -> "application/vnd.oasis.opendocument.presentation"
    "xls", "et" -> "application/vnd.ms-excel"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
    "rtf" -> "application/rtf"
    "epub" -> "application/epub+zip"
    "heic", "heif" -> "image/heif"
    "bmp" -> "image/bmp"
    "tif", "tiff" -> "image/tiff"
    "ico" -> "image/x-icon"
    "avif" -> "image/avif"
    "kt", "kts", "java", "py", "ts", "tsx", "jsx", "toml", "ini", "conf", "env",
    "plist", "zsh", "sh", "cc", "cpp", "hpp", "m", "mm", "php", "dart", "lua",
    "vue", "svelte", "gradle", "sql", "yaml", "yml", "xml" -> "text/plain"
    "woff" -> "font/woff"
    "woff2" -> "font/woff2"
    else -> URLConnection.guessContentTypeFromName(file.name) ?: "application/octet-stream"
}

private fun extractSafeHtmlFileName(html: String): String {
    val rawTitle = Regex("<title[^>]*>([^<]{1,48})</title>", RegexOption.IGNORE_CASE)
        .find(html)?.groupValues?.getOrNull(1)?.trim()
    val sanitized = rawTitle
        ?.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
        ?.trim('_', '.')
        ?.take(36)
        ?.takeIf { it.isNotBlank() }
    val shortId = UUID.randomUUID().toString().take(6)
    return if (sanitized != null) "$sanitized.html" else "page-$shortId.html"
}

/** Extract delivered HTML or SVG source from a model reply (fenced code block or raw document). */
fun extractHtmlSource(content: String): String? =
    Regex("```(?:html|htm)[^\\n]*\\r?\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        .find(content)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        ?: content.trim().takeIf { it.startsWith("<!doctype html", true) || it.startsWith("<html", true) }

fun extractSvgSource(content: String): String? =
    Regex("```svg[^\\n]*\\r?\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        .find(content)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        ?: content.trim().takeIf { it.startsWith("<svg", true) && it.contains("</svg>", true) }

/** Saving returned HTML/SVG is delivery, not execution. No model paths are trusted here. */
fun saveHtmlDelivery(root: File, content: String): LocalAttachment? {
    val html = extractHtmlSource(content)
    if (html != null) {
        root.mkdirs()
        val base = root.canonicalFile
        val head = html.take(1000).lowercase()
        val isWordHtml = head.contains("schemas-microsoft-com:office:word") || head.contains("word.document")
        val ext = if (isWordHtml) ".doc" else ".html"
        var name = extractSafeHtmlFileName(html).removeSuffix(".html") + ext
        var target = File(base, name)
        if (target.exists()) {
            val stem = name.removeSuffix(ext)
            name = "${stem}-${UUID.randomUUID().toString().take(4)}$ext"
            target = File(base, name)
        }
        target.writeText(html)
        return deliveryAttachment(base, name)
    }

    val svg = extractSvgSource(content)
    if (svg != null) {
        root.mkdirs()
        val base = root.canonicalFile
        val name = "graphic-${UUID.randomUUID().toString().take(6)}.svg"
        val target = File(base, name)
        target.writeText(svg)
        return deliveryAttachment(base, name)
    }

    return null
}

/**
 * Self-heal any HTML/SVG delivery attachment whose file on disk was truncated to 0 bytes or missing,
 * provided the original source still exists in the durable assistant message content.
 */
fun repairHtmlDeliveryIfEmpty(root: File, attachment: LocalAttachment, content: String): LocalAttachment {
    val isHtml = attachment.mimeType.equals("text/html", ignoreCase = true) ||
        attachment.name.endsWith(".html", ignoreCase = true) ||
        attachment.name.endsWith(".htm", ignoreCase = true)
    val isSvg = attachment.mimeType.equals("image/svg+xml", ignoreCase = true) ||
        attachment.name.endsWith(".svg", ignoreCase = true)
    if (!isHtml && !isSvg) return attachment
    val target = File(attachment.localPath)
    if (target.isFile && target.length() > 0L) return attachment
    val source = if (isHtml) extractHtmlSource(content) else extractSvgSource(content)
    if (source.isNullOrBlank()) return attachment
    return runCatching {
        val base = root.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (canonicalTarget.path.startsWith(base.path + File.separator)) {
            canonicalTarget.parentFile?.mkdirs()
            canonicalTarget.writeText(source)
            attachment.copy(sizeBytes = canonicalTarget.length())
        } else {
            attachment
        }
    }.getOrDefault(attachment)
}

/** The durable source stays in transport history; only the chat body hides delivered HTML/SVG code walls. */
fun deliveredReplyText(message: LocalMessage): String {
    val hasHtml = message.attachments.any { it.mimeType == "text/html" }
    val hasSvg = message.attachments.any { it.mimeType == "image/svg+xml" }
    if (!hasHtml && !hasSvg) return message.content
    val text = message.content.trim()
    if (hasHtml && (text.startsWith("<!doctype html", true) || text.startsWith("<html", true))) return ""
    if (hasSvg && text.startsWith("<svg", true)) return ""
    var cleaned = message.content
    if (hasHtml) cleaned = cleaned.replace(Regex("```(?:html|htm)\\s*\\n[\\s\\S]*?```", RegexOption.IGNORE_CASE), "")
    if (hasSvg) cleaned = cleaned.replace(Regex("```svg\\s*\\n[\\s\\S]*?```", RegexOption.IGNORE_CASE), "")
    return cleaned.trim()
}
