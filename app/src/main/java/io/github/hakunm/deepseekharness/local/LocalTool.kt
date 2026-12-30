package io.github.hakunm.deepseekharness.local

import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * 本机 agent 的一个工具。
 *
 * `parametersJson` 直接作为 OpenAI 兼容协议里 function 的 `parameters`（JSON Schema）。
 */
interface LocalTool {
    val name: String
    val description: String
    val parametersJson: String
    suspend fun execute(argumentsJson: String): String
}

/**
 * 工具注册表。
 *
 * 文件类工具被**限制在 [root] 之内**（App 私有目录或用户绑定的工作区目录），并拒绝符号链接逃逸与 `..` 穿越；
 * 同时自动兼容模型常见的前缀写法（如已绑定 `Download` 时传入 `Download/notes.txt`），并支持多格式文档读取。
 */
class LocalToolRegistry @JvmOverloads constructor(
    root: File,
    private val allowLoopbackHttp: Boolean = false,
    private val webSearchBingEndpoints: List<String>? = null,
    private val webSearchDdgEndpoint: String? = null,
) {

    /**
     * 当前工作区目录。切换本机工作区时更新，文件类工具随之被限制在新目录内
     * （沙箱 → 工作区，两级隔离）。
     */
    private var root: File = root

    init {
        root.mkdirs()
    }

    fun setRoot(newRoot: File) {
        newRoot.mkdirs()
        root = newRoot
    }

    fun currentRoot(): File = root

    val tools: List<LocalTool> = listOf(
        ReadFileTool(::resolve),
        WriteFileTool(::resolve),
        CreateOfficeDocumentTool(::resolve, ::currentRoot),
        ListFilesTool(::resolve),
        SearchFilesTool(::resolve),
        DeleteFileTool(::resolve, ::currentRoot),
        HttpGetTool(allowLoopbackHttp = allowLoopbackHttp),
        WebSearchTool(
            allowLoopbackHttp = allowLoopbackHttp,
            customBingEndpoints = webSearchBingEndpoints,
            customDdgEndpoint = webSearchDdgEndpoint,
        ),
    )

    fun find(name: String): LocalTool? = tools.find { it.name == name }

    /** Successful write/office results become durable display metadata, never request attachments. */
    fun writtenAttachment(arguments: String, output: String): LocalAttachment? {
        if (!output.startsWith("wrote ")) return null
        return runCatching {
            val argsObj = Json.parseToJsonElement(arguments).jsonObject
            val explicitPath = argsObj["path"]?.jsonPrimitive?.content
            val parsedFromOutput = Regex("""^wrote\s+(.+?)\s+\(""").find(output)?.groupValues?.getOrNull(1)?.trim()
            val path = parsedFromOutput?.takeIf { it.isNotBlank() }
                ?: explicitPath
                ?: argsObj["filename"]!!.jsonPrimitive.content
            val resolved = resolve(path)
            val rel = resolved.relativeTo(root.canonicalFile).path.replace(File.separatorChar, '/')
            deliveryAttachment(root, rel)
        }.getOrNull()
    }

    /** 供 OpenAI 兼容协议使用的 tools 数组（不含实际实现）。 */
    fun toolsJson(): String = tools.joinToString(",", "[", "]") { tool ->
        """{"type":"function","function":{"name":"${tool.name}","description":"${tool.description}","parameters":${tool.parametersJson}}}"""
    }

    /**
     * 生成当前绑定工作区的实时目录摘要（最多 2 层、默认 60 项），用于注入系统提示词，
     * 即使第三方中转代理过滤了 tool schema，模型也能第一时间看清工作区里的真实文件。
     */
    fun buildWorkspaceSummary(maxEntries: Int = 60, maxDepth: Int = 2): String {
        val base = root.canonicalFile
        if (!base.isDirectory) return "Workspace folder: ${base.name} (not created yet)"
        val lines = mutableListOf<String>()
        var truncated = false

        fun walk(dir: File, prefix: String, depth: Int) {
            if (lines.size >= maxEntries) {
                truncated = true
                return
            }
            val children = dir.listFiles()
                ?.filterNot { it.name.startsWith(".") }
                ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
                ?: return
            for (child in children) {
                if (lines.size >= maxEntries) {
                    truncated = true
                    return
                }
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (child.isDirectory) {
                    lines += "$rel/"
                    if (depth < maxDepth) {
                        walk(child, rel, depth + 1)
                    }
                } else {
                    lines += "$rel (${formatCompactSize(child.length())})"
                }
            }
        }

        walk(base, "", 1)
        return buildString {
            append("Bound workspace folder: ").append(base.name)
            if (lines.isEmpty()) {
                append("\n(Directory is currently empty)")
            } else {
                append("\nFiles (").append(lines.size).append(if (truncated) "+" else "").append("):\n")
                lines.forEach { append("- ").append(it).append('\n') }
                if (truncated) append("- ... (use list_files or search_files for more)")
            }
        }.trimEnd()
    }

    /**
     * 把相对路径解析到工作区沙箱内；越界直接抛错。
     * 智能去除多余的根文件夹名前缀（例如工作区为 `Download` 时，将 `Download/notes.txt` 解析为 `notes.txt`）。
     */
    internal fun resolve(path: String): File {
        val base = root.canonicalFile
        var cleaned = path.trim().replace('\\', '/')
        while (cleaned.startsWith("./")) cleaned = cleaned.removePrefix("./")
        cleaned = cleaned.trimStart('/')

        val rootName = base.name
        if (cleaned.equals(rootName, ignoreCase = true) && !File(base, cleaned).exists()) {
            cleaned = ""
        } else if (cleaned.length > rootName.length + 1 &&
            cleaned.startsWith("$rootName/", ignoreCase = true)
        ) {
            val direct = File(base, cleaned)
            val stripped = cleaned.substring(rootName.length + 1)
            val strippedFile = File(base, stripped)
            if (!direct.exists() && (strippedFile.exists() || strippedFile.parentFile?.exists() == true || !direct.parentFile.exists())) {
                cleaned = stripped
            }
        }

        val rawCandidate = File(base, cleaned.ifBlank { "." })
        NetworkSafety.assertContainedWithoutSymlinkEscape(base, rawCandidate, path)
        val target = rawCandidate.canonicalFile
        require(target.path == base.path || target.path.startsWith(base.path + File.separator)) {
            "path escapes sandbox: $path"
        }
        return target
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }

        fun formatCompactSize(bytes: Long): String = when {
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
            else -> "${bytes}B"
        }

        val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")
        val OFFICE_ZIP_EXTENSIONS = setOf("docx", "doc", "xlsx", "xls", "pptx", "ppt", "rtf", "odt", "ods", "odp")
        val HTML_EXTENSIONS = setOf("html", "htm", "xhtml")

        fun decodeSmartText(bytes: ByteArray): String? {
            if (bytes.isEmpty()) return ""
            // UTF-16 BOM detection
            if (bytes.size >= 2) {
                if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                    return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
                }
                if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                    return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
                }
            }
            // UTF-8 (strip optional BOM)
            val utf8Start = if (bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
            ) 3 else 0
            val utf8Result = runCatching {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, utf8Start, bytes.size - utf8Start))
                    .toString()
            }.getOrNull()
            if (utf8Result != null && !utf8Result.contains('\u0000')) {
                return utf8Result
            }
            // GB18030 / GBK fallback for Chinese Windows/Office files
            for (csName in listOf("GB18030", "GBK")) {
                val cs = runCatching { Charset.forName(csName) }.getOrNull() ?: continue
                val decoded = runCatching {
                    cs.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString()
                }.getOrNull()
                if (decoded != null && !decoded.contains('\u0000')) {
                    return decoded
                }
            }
            return null
        }

        fun stripXmlOrHtml(raw: String): String {
            var text = raw
                .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
                .replace(Regex("(?i)<(br|/p|/div|/tr|/li|/h[1-6]|w:p\\b|w:tr\\b|a:p\\b)[^>]*>"), "\n")
                .replace(Regex("<[^>]+>"), " ")
            text = text
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
            return text
                .lines()
                .map { it.replace(Regex("[ \\t\\r]+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        }

        fun extractOfficeZipText(file: File, ext: String): String? = runCatching {
            if (file.length() > 64L * 1024 * 1024) return@runCatching null
            if (ext in setOf("docx", "doc", "xlsx", "xls", "pptx", "ppt", "rtf")) {
                return@runCatching OfficeDocumentParser.extractPlainText(file, maxChars = 19_000).takeIf { it.isNotBlank() }
            }
            ZipFile(file).use { zip ->
                val content = zip.getEntry("content.xml") ?: return@use null
                val maxOdfBytes = 2 * 1024 * 1024
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                zip.getInputStream(content).use { input ->
                    while (total < maxOdfBytes) {
                        val read = input.read(buf, 0, minOf(buf.size, maxOdfBytes - total))
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        total += read
                    }
                }
                stripXmlOrHtml(out.toString(Charsets.UTF_8.name())).trim().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()

        fun extractPdfSummary(file: File, bytes: ByteArray): String {
            // Lightweight PDF literal text extraction (works in JVM unit tests and on Android)
            val latin = String(bytes, Charsets.ISO_8859_1)
            val pageCount = Regex("/Type\\s*/Page\\b").findAll(latin).count().coerceAtLeast(1)
            val literals = Regex("\\(([^()\\\\]{2,200})\\)").findAll(latin)
                .map { it.groupValues[1].trim() }
                .filter { s -> s.any { it.isLetterOrDigit() } && !s.startsWith("D:") }
                .take(400)
                .toList()
            return buildString {
                append("[PDF document: ${file.name}, ${formatCompactSize(file.length())}, ~$pageCount page(s)]\n")
                if (literals.isNotEmpty()) {
                    append(literals.joinToString(" "))
                } else {
                    append("(PDF contains compressed/scanned streams; no raw uncompressed text operators found)")
                }
            }
        }

        fun describeImageFile(file: File): String {
            val dims = runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                if (opts.outWidth > 0 && opts.outHeight > 0) "${opts.outWidth}x${opts.outHeight}" else null
            }.getOrNull()
            return buildString {
                append("[Image file: ${file.name}, size=${formatCompactSize(file.length())}")
                if (dims != null) append(", dimensions=$dims")
                append("]")
            }
        }

        fun isLikelyBinary(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return false
            val sampleLen = minOf(bytes.size, 4096)
            var nulCount = 0
            var ctrlCount = 0
            for (i in 0 until sampleLen) {
                val b = bytes[i].toInt() and 0xFF
                if (b == 0) nulCount++
                else if (b < 9 || (b in 14..31)) ctrlCount++
            }
            return nulCount > 0 || ctrlCount > sampleLen / 8
        }
    }

    private class ReadFileTool(private val resolve: (String) -> File) : LocalTool {
        override val name = "read_file"
        override val description = "读取工作区内的文件（支持纯文本 UTF-8/UTF-16/GBK、Word .docx/.doc、Excel .xlsx、PPT .pptx、HTML、PDF 文本及图片元信息）"
        override val parametersJson =
            """{"type":"object","properties":{"path":{"type":"string","description":"相对工作区路径"}},"required":["path"]}"""

        override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
            val path = json.parseToJsonElement(argumentsJson).jsonObject["path"]?.jsonPrimitive?.content.orEmpty()
            val file = resolve(path)
            if (!file.isFile) return@withContext "error: no such file: $path"
            val ext = file.extension.lowercase(Locale.ROOT)
            if (ext in IMAGE_EXTENSIONS) {
                return@withContext describeImageFile(file)
            }
            if (ext in OFFICE_ZIP_EXTENSIONS) {
                extractOfficeZipText(file, ext)?.let { return@withContext it.take(24_000) }
            }
            val maxReadBytes = 2 * 1024 * 1024
            val bytes = file.inputStream().use { input ->
                val target = minOf(file.length().coerceAtLeast(0L), maxReadBytes.toLong()).toInt()
                val buf = ByteArray(target)
                var offset = 0
                while (offset < target) {
                    val read = input.read(buf, offset, target - offset)
                    if (read <= 0) break
                    offset += read
                }
                if (offset == buf.size) buf else buf.copyOf(offset)
            }
            if (ext == "pdf" || (bytes.size >= 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "%PDF")) {
                return@withContext extractPdfSummary(file, bytes).take(24_000)
            }
            val decoded = decodeSmartText(bytes)
            if (decoded != null) {
                val trimmedStart = decoded.trimStart().lowercase(Locale.ROOT)
                val looksHtml = ext in HTML_EXTENSIONS ||
                    (ext == "doc" && (trimmedStart.startsWith("<!doctype") || trimmedStart.startsWith("<html") || trimmedStart.contains("<body") || trimmedStart.contains("<w:worddocument")))
                val output = if (looksHtml) stripXmlOrHtml(decoded) else decoded
                return@withContext output.take(24_000)
            }
            if (ext == "doc") {
                // Legacy OLE2 .doc best-effort printable text extraction
                val printable = String(bytes, Charsets.UTF_16LE)
                    .replace(Regex("[^\\p{L}\\p{N}\\p{P}\\p{Zs}\\n\\r\\t]"), " ")
                    .replace(Regex("[ ]{2,}"), " ")
                    .trim()
                if (printable.length >= 20) {
                    return@withContext "[Legacy .doc extracted text]\n${printable.take(20_000)}"
                }
            }
            val hexPreview = bytes.take(16).joinToString(" ") { String.format(Locale.US, "%02X", it) }
            "[Binary file: ${file.name}, size=${formatCompactSize(file.length())}, ext=${ext.ifBlank { "none" }}, magic=$hexPreview]"
        }
    }

    private class WriteFileTool(private val resolve: (String) -> File) : LocalTool {
        override val name = "write_file"
        override val description = "把文本写入工作区内的文件（覆盖，自动创建父目录）"
        override val parametersJson =
            """{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"}},"required":["path","content"]}"""

        override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
            val rootObj = json.parseToJsonElement(argumentsJson).jsonObject
            val path = rootObj["path"]?.jsonPrimitive?.content.orEmpty()
            val content = rootObj["content"]?.jsonPrimitive?.content.orEmpty()
            val file = resolve(path)
            if (java.nio.file.Files.isSymbolicLink(file.toPath())) {
                throw IllegalArgumentException("refusing to write through symbolic link: $path")
            }
            file.parentFile?.mkdirs()
            SafeFileImporter.writeBytesAtomically(file, content.toByteArray(Charsets.UTF_8))
            "wrote ${content.length} chars to $path"
        }
    }

    private class ListFilesTool(private val resolve: (String) -> File) : LocalTool {
        override val name = "list_files"
        override val description = "递归列出工作区内目录的文件和子目录（默认 2 层）"
        override val parametersJson =
            """{"type":"object","properties":{"path":{"type":"string","description":"可选子目录，空为根目录"},"depth":{"type":"integer","description":"递归深度（1-3，默认 2）"}},"required":[]}"""

        override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
            val obj = runCatching { json.parseToJsonElement(argumentsJson).jsonObject }.getOrNull()
            val path = obj?.get("path")?.jsonPrimitive?.content.orEmpty()
            val maxDepth = (obj?.get("depth")?.jsonPrimitive?.intOrNull ?: 2).coerceIn(1, 3)
            val dir = resolve(path)
            if (!dir.isDirectory) return@withContext "error: not a directory: $path"
            val out = mutableListOf<String>()
            val limit = 120

            fun walk(current: File, prefix: String, depth: Int) {
                if (out.size >= limit) return
                val entries = current.listFiles()
                    ?.filterNot { it.name.startsWith(".") }
                    ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
                    ?: return
                for (entry in entries) {
                    if (out.size >= limit) return
                    val rel = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                    if (entry.isDirectory) {
                        out += "$rel/"
                        if (depth < maxDepth) walk(entry, rel, depth + 1)
                    } else {
                        out += "$rel (${entry.length()}B)"
                    }
                }
            }

            walk(dir, "", 1)
            out.joinToString("\n").ifEmpty { "(empty)" }
        }
    }

    private class SearchFilesTool(private val resolve: (String) -> File) : LocalTool {
        override val name = "search_files"
        override val description = "按文件名或文本关键词搜索当前工作区内的文件"
        override val parametersJson =
            """{"type":"object","properties":{"query":{"type":"string","description":"要搜索的关键字"},"path":{"type":"string","description":"可选子目录"}},"required":["query"]}"""

        override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
            val obj = json.parseToJsonElement(argumentsJson).jsonObject
            val query = obj["query"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (query.isEmpty()) return@withContext "error: query cannot be empty"
            val subPath = obj["path"]?.jsonPrimitive?.content.orEmpty()
            val dir = resolve(subPath)
            if (!dir.isDirectory) return@withContext "error: not a directory: $subPath"

            val hits = mutableListOf<String>()
            val maxHits = 40
            val baseCanonical = dir.canonicalFile

            fun scan(current: File, depth: Int) {
                if (hits.size >= maxHits || depth > 4) return
                val children = current.listFiles()?.filterNot { it.name.startsWith(".") }?.sortedBy { it.name } ?: return
                for (child in children) {
                    if (hits.size >= maxHits) return
                    val childCanonical = runCatching { child.canonicalFile }.getOrNull() ?: continue
                    val inside = childCanonical.path == baseCanonical.path ||
                        childCanonical.path.startsWith(baseCanonical.path + File.separator)
                    if (!inside) continue
                    val rel = childCanonical.relativeTo(baseCanonical).path.replace(File.separatorChar, '/')
                    if (child.isDirectory) {
                        if (child.name.contains(query, ignoreCase = true)) {
                            hits += "[dir] $rel/"
                        }
                        scan(child, depth + 1)
                    } else {
                        if (child.name.contains(query, ignoreCase = true)) {
                            hits += "[name] $rel"
                        }
                        val ext = child.extension.lowercase(Locale.ROOT)
                        if (ext !in IMAGE_EXTENSIONS && child.length() in 1..(512 * 1024)) {
                            val bytes = runCatching { child.readBytes() }.getOrNull() ?: continue
                            if (!isLikelyBinary(bytes)) {
                                val text = decodeSmartText(bytes) ?: continue
                                text.lineSequence().forEachIndexed { lineIdx, line ->
                                    if (hits.size < maxHits && line.contains(query, ignoreCase = true)) {
                                        hits += "$rel:${lineIdx + 1}: ${line.trim().take(140)}"
                                    }
                                }
                            }
                        }
                    }
                }
            }

            scan(dir, 1)
            hits.joinToString("\n").ifEmpty { "No matches for \"$query\"" }
        }
    }

    private class DeleteFileTool(
        private val resolve: (String) -> File,
        private val rootProvider: () -> File,
    ) : LocalTool {
        override val name = "delete_file"
        override val description = "删除工作区内的单个文件或空目录"
        override val parametersJson =
            """{"type":"object","properties":{"path":{"type":"string","description":"相对工作区路径"}},"required":["path"]}"""

        override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
            val path = json.parseToJsonElement(argumentsJson).jsonObject["path"]?.jsonPrimitive?.content.orEmpty()
            if (path.isBlank()) return@withContext "error: path cannot be empty"
            val file = resolve(path)
            val base = rootProvider().canonicalFile
            if (file.canonicalFile == base) return@withContext "error: cannot delete workspace root"
            if (!file.exists()) return@withContext "error: no such file: $path"
            if (file.isDirectory && file.listFiles()?.isNotEmpty() == true) {
                return@withContext "error: directory is not empty: $path"
            }
            if (file.delete()) "deleted $path" else "error: failed to delete $path"
        }
    }

    private class HttpGetTool(private val allowLoopbackHttp: Boolean = false) : LocalTool {
        override val name = "http_get"
        override val description = "发起一个 HTTP GET 请求并返回响应文本（最多 20000 字符）"
        override val parametersJson =
            """{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}"""

        private val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        private fun formatHttpResponseBody(bytes: ByteArray): String {
            val rawBody = String(bytes, Charsets.UTF_8)
            val prefixLower = rawBody.take(512).lowercase(Locale.ROOT)
            return if (prefixLower.contains("<html") || prefixLower.contains("<!doctype")) {
                WebSearchParser.stripMarkupTags(rawBody.take(48_000)).take(12_000)
            } else {
                rawBody.take(20_000)
            }
        }

        override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
            val url = json.parseToJsonElement(argumentsJson).jsonObject["url"]?.jsonPrimitive?.content.orEmpty()
            val trimmed = url.trim()
            if (allowLoopbackHttp) {
                require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                    "only http/https URLs are allowed"
                }
                val request = Request.Builder().url(trimmed).get().build()
                return@withContext runCatching {
                    http.newCall(request).execute().use { response ->
                        val bytes = NetworkSafety.readBoundedBytes(response, maxBytes = 512 * 1024, failOnExceed = false)
                        "HTTP ${response.code}\n" + formatHttpResponseBody(bytes)
                    }
                }.getOrElse { error -> "error: ${error.message}" }
            }
            val safeUrl = NetworkSafety.validateSafeHttpUrl(trimmed, requireHttps = false)
            val request = Request.Builder().url(safeUrl).get().build()
            runCatching {
                NetworkSafety.executeWithSafeRedirects(http, request, requireHttps = false).use { response ->
                    val bytes = NetworkSafety.readBoundedBytes(response, maxBytes = 512 * 1024, failOnExceed = false)
                    "HTTP ${response.code}\n" + formatHttpResponseBody(bytes)
                }
            }.getOrElse { error -> "error: ${error.message}" }
        }
    }

    private class WebSearchTool(
        private val allowLoopbackHttp: Boolean = false,
        private val customBingEndpoints: List<String>? = null,
        private val customDdgEndpoint: String? = null,
    ) : LocalTool {
        override val name = "web_search"
        override val description =
            "Search the public internet for companies, organizations, news, documentation, facts, people, and general knowledge. Prefer web_search for any research or information lookup (NEVER substitute search_places for web research)."
        override val parametersJson =
            """{"type":"object","properties":{"query":{"type":"string","description":"Search query keywords (e.g. '厦门 纸猴子 公司 工商 官网', 'Kotlin coroutines guide')"},"count":{"type":"integer","description":"Optional number of results to return (1-10, default 6)."}},"required":["query"]}"""

        private val http = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
            val obj = runCatching { json.parseToJsonElement(argumentsJson).jsonObject }.getOrNull()
            val query = obj?.get("query")?.jsonPrimitive?.content?.trim().orEmpty()
            if (query.isEmpty()) return@withContext "error: query is required"
            val requested = obj?.get("count")?.jsonPrimitive?.intOrNull
                ?: obj?.get("max_results")?.jsonPrimitive?.intOrNull
                ?: 6
            val limit = requested.coerceIn(1, 10)
            val encoded = WebSearchParser.percentEncodeQuery(query)

            val bingUrls = customBingEndpoints?.map { template ->
                if (template.contains("{query}")) template.replace("{query}", encoded)
                else "$template${if ('?' in template) "&" else "?"}q=$encoded&format=rss"
            } ?: listOf(
                "https://cn.bing.com/search?q=$encoded&format=rss",
                "https://www.bing.com/search?q=$encoded&format=rss",
            )
            for (endpoint in bingUrls) {
                val body = fetchBoundedText(endpoint) ?: continue
                val items = WebSearchParser.parseRssItems(body, limit = limit)
                if (items.isNotEmpty()) {
                    return@withContext formatResults(query, items)
                }
            }

            val ddgUrl = customDdgEndpoint?.let { template ->
                if (template.contains("{query}")) template.replace("{query}", encoded)
                else "$template${if ('?' in template) "&" else "?"}q=$encoded"
            } ?: "https://html.duckduckgo.com/html/?q=$encoded"
            val ddgHtml = fetchBoundedText(ddgUrl)
            if (ddgHtml != null) {
                val items = WebSearchParser.parseDuckDuckGoHtml(ddgHtml, limit = limit)
                if (items.isNotEmpty()) {
                    return@withContext formatResults(query, items)
                }
            }

            "No web search results returned for \"$query\". Try refining keywords or answering from existing knowledge."
        }

        private fun fetchBoundedText(url: String): String? = runCatching {
            val request = Request.Builder()
                .url(if (allowLoopbackHttp) url else NetworkSafety.validateSafeHttpUrl(url, requireHttps = true).toString())
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36")
                .get()
                .build()
            val callResp = if (allowLoopbackHttp) {
                http.newCall(request).execute()
            } else {
                NetworkSafety.executeWithSafeRedirects(http, request, requireHttps = true)
            }
            callResp.use { resp ->
                if (resp.code !in 200..299) return@use null
                val bytes = NetworkSafety.readBoundedBytes(resp, maxBytes = 384 * 1024, failOnExceed = false)
                String(bytes, Charsets.UTF_8)
            }
        }.getOrNull()

        private fun formatResults(query: String, items: List<WebSearchResultItem>): String {
            val formatted = items.mapIndexed { idx, item ->
                buildString {
                    append("${idx + 1}. ${item.title}\n   URL: ${item.link}")
                    if (item.snippet.isNotBlank()) {
                        append("\n   摘要: ${item.snippet}")
                    }
                }
            }.joinToString("\n\n")
            return "Web search results for \"$query\":\n\n$formatted"
        }
    }
}

data class WebSearchResultItem(
    val title: String,
    val link: String,
    val snippet: String,
)

object WebSearchParser {
    private val scriptStyleRegex = Regex("""(?is)<(script|style)[^>]*>.*?</\1>""")
    private val blockBreakRegex = Regex("""(?i)<(br|/p|/div|/tr|/li|/h[1-6])[^>]*>""")
    private val anyTagRegex = Regex("""<[^>]+>""")
    private val numericEntityRegex = Regex("""&#(x?[0-9a-fA-F]+);""")
    private val rssItemRegex = Regex("""(?is)<item\b[^>]*>(.*?)</item>""")
    private val ddgLinkRegex = Regex("""(?is)<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""")

    fun percentEncodeQuery(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            val unreserved = (c in 'A'.code..'Z'.code) || (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (unreserved) out.append(c.toChar())
            else out.append(String.format(Locale.US, "%%%02X", c))
        }
        return out.toString()
    }

    fun stripMarkupTags(raw: String): String {
        var text = scriptStyleRegex.replace(raw, " ")
        text = blockBreakRegex.replace(text, "\n")
        text = anyTagRegex.replace(text, " ")
        text = unescapeEntities(text)
        return text.lines()
            .map { it.replace(Regex("""[ \t\r]+"""), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun unescapeEntities(raw: String): String {
        val withNumeric = numericEntityRegex.replace(raw) { m ->
            val token = m.groupValues[1]
            val cp = if (token.startsWith("x", ignoreCase = true)) {
                token.substring(1).toIntOrNull(16)
            } else {
                token.toIntOrNull(10)
            }
            if (cp != null && cp in 0x09..0x10FFFF && Character.isValidCodePoint(cp)) {
                String(Character.toChars(cp))
            } else {
                m.value
            }
        }
        return withNumeric
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }

    private fun extractRssTag(block: String, tag: String): String {
        val regex = Regex("""(?is)<$tag\b[^>]*>(.*?)</$tag>""")
        val raw = regex.find(block)?.groupValues?.getOrNull(1).orEmpty().trim()
        val unwrapped = if (raw.startsWith("<![CDATA[") && raw.endsWith("]]>")) {
            raw.removePrefix("<![CDATA[").removeSuffix("]]>")
        } else {
            raw
        }
        return unwrapped
    }

    fun parseRssItems(xml: String, limit: Int = 8): List<WebSearchResultItem> {
        val items = mutableListOf<WebSearchResultItem>()
        for (match in rssItemRegex.findAll(xml)) {
            if (items.size >= limit) break
            val block = match.groupValues[1]
            val title = stripMarkupTags(extractRssTag(block, "title")).replace('\n', ' ').trim()
            val link = unescapeEntities(extractRssTag(block, "link")).trim()
            val desc = stripMarkupTags(extractRssTag(block, "description")).replace('\n', ' ').trim().take(260)
            if (title.isNotEmpty() && link.isNotEmpty()) {
                items += WebSearchResultItem(title = title, link = link, snippet = desc)
            }
        }
        return items
    }

    fun parseDuckDuckGoHtml(html: String, limit: Int = 8): List<WebSearchResultItem> {
        val out = mutableListOf<WebSearchResultItem>()
        for (match in ddgLinkRegex.findAll(html)) {
            if (out.size >= limit) break
            val rawHref = unescapeEntities(match.groupValues[1]).trim()
            val title = stripMarkupTags(match.groupValues[2]).replace('\n', ' ').trim()
            if (title.isEmpty() || rawHref.isEmpty()) continue
            var cleanUrl = rawHref
            val queryIdx = rawHref.indexOf('?')
            if (queryIdx >= 0) {
                val queryPart = rawHref.substring(queryIdx + 1)
                val uddg = queryPart.split('&')
                    .mapNotNull { kv ->
                        val eq = kv.indexOf('=')
                        if (eq > 0 && kv.substring(0, eq) == "uddg") kv.substring(eq + 1) else null
                    }
                    .firstOrNull()
                if (!uddg.isNullOrBlank()) {
                    cleanUrl = runCatching { java.net.URLDecoder.decode(uddg, "UTF-8") }.getOrDefault(uddg)
                }
            }
            out += WebSearchResultItem(title = title, link = cleanUrl, snippet = "")
        }
        return out
    }
}

/**
 * Local tool wrapping [io.github.hakunm.deepseekharness.voice.AndroidLivePlaceService]
 * so chat turns (gated strictly like iOS v1.3.2 build 10304 `search_places`) can discover real
 * physical nearby places quickly and attach a compact collapsed bar beneath the assistant reply.
 */
class SearchPlacesTool(
    private val context: android.content.Context,
    private val onPlacesFound: (List<io.github.hakunm.deepseekharness.voice.PlaceCardItem>) -> Unit = {},
) : LocalTool {
    private val json = Json { ignoreUnknownKeys = true }

    override val name = "search_places"
    override val description =
        "Search physical nearby stores, restaurants, cafes, or attractions using real map POI data. ONLY call this tool (at most once per turn) when the user explicitly asks for physical addresses, nearby shops/food, or map navigation. NEVER call this for company background research, general knowledge, or when the user asks not to use maps."
    override val parametersJson =
        """{"type":"object","properties":{"query":{"type":"string","description":"要搜索的地点名称、类型或关键词，例如 咖啡馆、川菜、药店、公园"},"location":{"type":"string","description":"可选的城市、商圈或区域；省略则使用设备当前位置"},"category":{"type":"string","description":"可选类别标签，例如 美食、咖啡、景点"}},"required":["query"]}"""

    override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
        val obj = runCatching { json.parseToJsonElement(argumentsJson).jsonObject }.getOrNull()
        val query = obj?.get("query")?.jsonPrimitive?.content?.trim().orEmpty()
        if (query.isEmpty()) return@withContext "error: query cannot be empty"
        val location = obj?.get("location")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
        val category = obj?.get("category")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() } ?: "地点"
        val places = runCatching {
            io.github.hakunm.deepseekharness.voice.AndroidLivePlaceService.searchRealPlaces(
                context = context.applicationContext,
                query = query,
                locationQuery = location,
                fallbackCategory = category,
                maxCount = 3,
            )
        }.getOrDefault(emptyList())
        if (places.isEmpty()) {
            return@withContext "No places matched '$query'; answer concisely or use web_search instead."
        }
        onPlacesFound(places)
        buildString {
            appendLine("Found ${places.size} places (attached as a collapsed compact bar beneath your reply):")
            places.forEachIndexed { idx, p ->
                append("${idx + 1}. ${p.name} (${p.category}) — ${p.address}")
                p.formattedDistance?.let { append(" [$it]") }
                appendLine()
            }
            append("Answer concisely using these results without calling search_places again.")
        }.trimEnd()
    }
}
