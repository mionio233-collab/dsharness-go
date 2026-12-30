package io.github.hakunm.deepseekharness.local

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** 一个已导入/已下载的本地 GGUF 模型。 */
@Serializable
data class LocalModel(
    val id: String,
    /** 显示名，默认取文件名去掉 .gguf */
    val name: String,
    /** GGUF 文件的绝对路径 */
    val path: String,
    val sizeBytes: Long,
    val addedAt: Long,
    val contextSize: Int = 4096,
    val nThreads: Int = 4,
    /** 对话模板标识，见 [LocalChatTemplates]。旧数据缺省时按文件名推断。 */
    val template: String = LocalChatTemplates.guessFromFileName(File(path).name),
    /** 来自预置目录时的条目 id；手动导入的为 null。 */
    val catalogId: String? = null,
    /** Auto prefers a detected GPU; CPU is available for driver compatibility. */
    val cpuOnly: Boolean = false,
) {
    /** 按 CPU 核心数给出默认线程数：大核用一半，至少 2、最多 8。 */
    companion object {
        fun defaultThreads(): Int =
            (Runtime.getRuntime().availableProcessors() * 3 / 4).coerceIn(4, 8)

        /** stable-diffusion.cpp has historically been stable on 4 threads on big.LITTLE phones. */
        fun defaultImageThreads(): Int =
            (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 8)
    }
}

/**
 * 本地 GGUF 模型注册表。
 *
 * 使用普通 SharedPreferences（不含密钥，无需加密）持久化。
 * 模型文件存放在 [modelsDir]：既可由预置目录下载写入，也可由用户手动复制后 [scanDir] 自动登记。
 */
class LocalModelStore(private val context: Context) {
    init { ResidentInferenceSession.initialize(context) }

    val modelsDir: File
        get() = context.getExternalFilesDir("models") ?: context.filesDir.resolve("models")

    private val prefs = context.getSharedPreferences("local_model_store", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun decode(raw: String?): List<LocalModel> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString<List<LocalModel>>(raw) }.getOrDefault(emptyList())

    private var threadsMigrated = false

    private fun migrateThreadsOnce() {
        if (threadsMigrated) return
        threadsMigrated = true
        if (prefs.getBoolean("threads_v2", false)) return
        val models = decode(prefs.getString(KEY_MODELS, null))
        val target = LocalModel.defaultThreads()
        if (models.any { it.nThreads <= 4 }) {
            val updated = models.map { if (it.nThreads <= 4) it.copy(nThreads = target) else it }
            prefs.edit().putString(KEY_MODELS, json.encodeToString(updated)).putBoolean("threads_v2", true).apply()
        } else {
            prefs.edit().putBoolean("threads_v2", true).apply()
        }
    }

    fun list(): List<LocalModel> {
        migrateThreadsOnce()
        return decode(prefs.getString(KEY_MODELS, null)).sortedByDescending { it.addedAt }
    }

    /** 登记一个模型；相同 path 已存在时直接返回既有记录（幂等）。 */
    fun add(
        path: String,
        name: String? = null,
        contextSize: Int = 4096,
        nThreads: Int = LocalModel.defaultThreads(),
        template: String = LocalChatTemplates.guessFromFileName(File(path).name),
        catalogId: String? = null,
    ): LocalModel {
        require(!LocalVisionCatalog.isProjectorFile(File(path).name)) { "视觉投影不能作为聊天模型导入，请从对应模型目录下载配对投影。" }
        require(!LocalImageModelCatalog.isImageModelFile(File(path).name)) { "生图模型不能作为聊天模型导入，请在本地生图模型里下载。" }
        val file = File(path)
        if (file.isFile && file.extension.equals("gguf", ignoreCase = true)) {
            require(GGUFIntegrityValidator.hasValidGGUFHeader(file)) {
                "无效的 GGUF 模型文件：${file.name}（文件头并非标准 GGUF 魔数）"
            }
        }
        val existing = list()
        existing.firstOrNull { it.path == path }?.let { return it }
        val model = LocalModel(
            id = UUID.randomUUID().toString(),
            name = name ?: file.nameWithoutExtension,
            path = path,
            sizeBytes = runCatching { file.length() }.getOrDefault(0L),
            addedAt = System.currentTimeMillis(),
            contextSize = contextSize,
            nThreads = nThreads,
            template = template,
            catalogId = catalogId,
        )
        persist(existing + model)
        return model
    }

    fun update(model: LocalModel) = persist(list().map { if (it.id == model.id) model else it })

    /** 移除记录；[deleteFile] 为 true 时先取消下载并删除文件（仅限模型目录内的文件）。 */
    fun remove(id: String, deleteFile: Boolean = false) {
        val target = list().firstOrNull { it.id == id }
        target?.catalogId?.let { ModelDownloader.cancel(it) }
        persist(list().filterNot { it.id == id })
        if (deleteFile && target != null) {
            val file = File(target.path)
            val inside = runCatching { file.canonicalFile.parentFile == modelsDir.canonicalFile }
                .getOrDefault(false)
            if (inside) file.delete()
        }
    }

    fun findByCatalogId(catalogId: String): LocalModel? = list().firstOrNull { it.catalogId == catalogId }

    /**
     * 扫描 [modelsDir] 下的 .gguf 文件：
     * 新文件自动登记（能与预置目录条目对上时带上正确的对话模板），已失效的路径移除。
     */
    fun scanDir(): List<LocalModel> {
        val dir = modelsDir
        dir.mkdirs()
        val knownPaths = list().map { it.path }.toSet()
        dir.listFiles { f ->
            f.isFile && f.extension.lowercase() == "gguf" &&
                !LocalVisionCatalog.isProjectorFile(f.name) &&
                !LocalImageModelCatalog.isImageModelFile(f.name) &&
                GGUFIntegrityValidator.hasValidGGUFHeader(f)
        }?.forEach { file ->
            if (file.absolutePath !in knownPaths) {
                val catalog = LocalModelCatalog.models.firstOrNull {
                    it.fileName == file.name && it.sizeBytes == file.length()
                }
                if (catalog != null) {
                    add(file.absolutePath, "${catalog.name} · ${catalog.quantization}", 4096,
                        template = catalog.template, catalogId = catalog.id)
                } else {
                    add(file.absolutePath)
                }
            }
        }
        val current = list()
        val valid = current.filter {
            val f = File(it.path)
            f.isFile && !LocalVisionCatalog.isProjectorFile(f.name) &&
                !LocalImageModelCatalog.isImageModelFile(f.name) &&
                (!f.extension.equals("gguf", ignoreCase = true) || GGUFIntegrityValidator.hasValidGGUFHeader(f))
        }
        if (valid.size != current.size) persist(valid)
        return list()
    }

    /** 未完成的下载分片文件（用于「继续下载」）。 */
    fun partialFile(fileName: String): File = File(modelsDir, "$fileName.part")

    private fun persist(models: List<LocalModel>) {
        prefs.edit().putString(KEY_MODELS, json.encodeToString(models)).apply()
    }

    private companion object {
        const val KEY_MODELS = "models_v1"
    }
}
