package io.github.hakunm.deepseekharness.plugins

import android.content.Context
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

data class GoThemeMedia(val key: String, val kind: String, val folder: File? = null)

/** Theme media is copied into app-private storage; source URIs and permissions are not retained. */
class GoThemeMediaStore(context: Context) {
    val root = File(context.filesDir, "go-theme-media").apply { mkdirs() }
    fun resolve(key: String?): GoThemeMedia? {
        if (key == null || !Regex("[a-f0-9-]{36}").matches(key)) return null
        val marker = File(root, "$key.type").takeIf { it.isFile }?.readText()?.trim() ?: return null
        if (marker == "web") {
            val folder = File(root, key)
            return GoThemeMedia(key, marker, folder).takeIf { File(folder, "index.html").isFile }
        }
        val file = root.listFiles()?.firstOrNull { it.name.startsWith("$key.") && it.name != "$key.type" } ?: return null
        return GoThemeMedia(key, marker, file.parentFile).takeIf { file.isFile }
    }
    fun file(media: GoThemeMedia): File = if (media.kind == "web") File(media.folder, "index.html") else
        root.listFiles()!!.first { it.name.startsWith("${media.key}.") && it.name != "${media.key}.type" }
    fun importMedia(input: InputStream, extension: String): String {
        val ext = extension.lowercase()
        val kind = when (ext) {
            "mp4", "webm", "mov" -> "video"
            "gif", "webp", "png", "jpg", "jpeg", "avif" -> "image"
            else -> error("不支持此背景格式")
        }
        val key = UUID.randomUUID().toString()
        val target = File(root, "$key.$ext")
        val pending = File(root, "$key.pending")
        val bytes = GoPluginFormat.read(input, MAX_BYTES.toInt())
        require(bytes.isNotEmpty()) { "背景文件为空" }
        pending.writeBytes(bytes)
        require(pending.renameTo(target)) { "无法保存背景" }
        File(root, "$key.type").writeText(kind)
        return key
    }
    fun importWeb(input: InputStream): String {
        val key = UUID.randomUUID().toString()
        val folder = File(root, key).apply { mkdirs() }
        try {
            var total = 0L; var count = 0
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= 500) { "Web 壁纸包文件过多" }
                    val file = safe(folder, entry.name.trimEnd('/'))
                    if (entry.isDirectory) { file.mkdirs(); continue }
                    require(file.extension.lowercase() in ALLOWED_WEB) { "Web 壁纸包含不支持的文件：${file.name}" }
                    val bytes = GoPluginFormat.read(zip, 16 * 1024 * 1024)
                    total += bytes.size
                    require(total <= MAX_BYTES) { "Web 壁纸解压后超过 64 MB" }
                    require(!file.exists())
                    file.parentFile!!.mkdirs(); file.writeBytes(bytes)
                }
            }
            require(File(folder, "index.html").isFile) { "ZIP 根目录需要 index.html" }
            File(root, "$key.type").writeText("web")
            return key
        } catch (e: Exception) {
            if (folder.canonicalFile.parentFile == root.canonicalFile) folder.deleteRecursively()
            throw e
        }
    }
    companion object {
        private const val MAX_BYTES = 64L * 1024 * 1024
        private val ALLOWED_WEB = setOf("html", "htm", "css", "js", "mjs", "json", "png", "jpg", "jpeg", "webp", "gif", "svg", "woff", "woff2", "ttf", "otf", "mp4", "webm", "mp3", "ogg", "wav")
        internal fun safe(root: File, entry: String): File {
            require(entry.isNotBlank() && entry.length <= 240 && !entry.startsWith("/") && !entry.contains('\\') && !entry.contains(':') &&
                entry.split('/').none { it.isBlank() || it == "." || it == ".." }) { "Web 壁纸路径无效" }
            val file = File(root, entry).canonicalFile
            require(file.toPath().startsWith(root.canonicalFile.toPath())) { "Web 壁纸路径越界" }
            return file
        }
    }
}
