package io.github.hakunm.deepseekharness.plugins

import android.content.Context
import kotlinx.serialization.json.*
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Model archives contain data only. The user-supplied Cubism Core is imported separately. */
class GoLive2dFiles(context: Context) {
    val root = File(context.filesDir, "go-live2d").apply { mkdirs() }
    val core get() = File(root, "live2dcubismcore.min.js")
    fun importCore(input: InputStream) {
        val bytes = GoPluginFormat.read(input, 8 * 1024 * 1024)
        require(bytes.toString(Charsets.UTF_8).contains("Live2DCubismCore")) { "请选择官方 live2dcubismcore.min.js" }
        val pending = File(root, "core.pending"); pending.writeBytes(bytes)
        java.nio.file.Files.move(pending.toPath(), core.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
    fun model(key: String): File? {
        if (!Regex("[a-f0-9-]{36}").matches(key)) return null
        val folder = File(root, key)
        val path = File(folder, "model-path.txt").takeIf { it.isFile }?.readText() ?: return null
        return safeFile(folder, path).takeIf { it.isFile }
    }
    fun importModel(input: InputStream): String {
        val key = UUID.randomUUID().toString()
        val folder = File(root, key).apply { mkdirs() }
        try {
            var count = 0; var total = 0L
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= 500) { "模型文件过多" }
                    val file = safeFile(folder, entry.name.trimEnd('/'))
                    if (entry.isDirectory) { file.mkdirs(); continue }
                    require(file.extension.lowercase() in setOf("json", "moc3", "png", "jpg", "jpeg", "webp", "txt", "md")) { "模型包含不支持的文件：${file.name}" }
                    val bytes = GoPluginFormat.read(zip, 32 * 1024 * 1024)
                    total += bytes.size; require(total <= 128 * 1024 * 1024) { "模型解压后超过 128 MB" }
                    require(!file.exists()) { "模型文件重复" }
                    file.parentFile!!.mkdirs(); file.writeBytes(bytes)
                }
            }
            val models = folder.walkTopDown().filter { it.name.endsWith(".model3.json") }.toList()
            require(models.size == 1) { "ZIP 中需包含一个 .model3.json 模型" }
            val model = models.single()
            validateModel(folder, model)
            File(folder, "model-path.txt").writeText(model.relativeTo(folder).invariantSeparatorsPath)
            return key
        } catch (e: Exception) {
            // Only this freshly created UUID directory is removed, never user-selected paths.
            check(folder.canonicalFile.parentFile == root.canonicalFile)
            folder.deleteRecursively(); throw e
        }
    }
    companion object {
        internal fun safeFile(root: File, path: String): File {
            require(path.isNotBlank() && path.length <= 240 && !path.contains('\\') && !path.contains(':') && !path.startsWith('/') && path.split('/').none { it == ".." || it == "." || it.isBlank() }) { "模型路径无效" }
            val file = File(root, path).canonicalFile
            require(file.toPath().startsWith(root.canonicalFile.toPath())) { "模型路径越界" }
            return file
        }
        internal fun validateModel(root: File, model: File) {
            val value = Json.parseToJsonElement(model.inputStream().use { GoPluginFormat.read(it, 1024 * 1024) }.toString(Charsets.UTF_8)).jsonObject
            require(value["Version"]?.jsonPrimitive?.intOrNull == 3) { "仅支持 Cubism 3+ model3 格式" }
            val refs = value.getValue("FileReferences").jsonObject
            fun exists(path: String) {
                val file = safeFile(model.parentFile!!, path)
                require(file.toPath().startsWith(root.canonicalFile.toPath()) && file.isFile) { "模型缺少资源：$path" }
            }
            exists(refs.getValue("Moc").jsonPrimitive.content)
            val textures = refs.getValue("Textures").jsonArray
            require(textures.size in 1..16)
            textures.forEach { exists(it.jsonPrimitive.content) }
            fun walk(element: JsonElement) {
                when (element) {
                    is JsonObject -> element.forEach { (key, child) -> if (key == "File") exists(child.jsonPrimitive.content) else walk(child) }
                    is JsonArray -> element.forEach(::walk)
                    else -> Unit
                }
            }
            listOf("Physics", "Pose", "UserData", "DisplayInfo").forEach { refs[it]?.jsonPrimitive?.contentOrNull?.let(::exists) }
            refs["Motions"]?.let(::walk); refs["Expressions"]?.let(::walk)
        }
    }
}
