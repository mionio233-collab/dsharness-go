package io.github.hakunm.deepseekharness.local

import java.io.File

/** Verified using HF /api/models/{repo}?blobs=true. No weights fetched during development. */
object LocalVisionCatalog {
    val projectors = listOf(
        CatalogModel(
            id = "qwen4-35b-a3b-vision", name = "Qwen4 35B-A3B 视觉投影", repo = "ggml-org/Qwen4-35B-A3B-GGUF",
            fileName = "mmproj-Qwen4-35B-A3B-Q8_0.gguf", sizeBytes = 614_194_208L, params = "35B-A3B",
            template = LocalChatTemplates.QWEN35, minRamGb = 24,
            note = "配对 Qwen4 35B-A3B 主模型使用，开启端侧原生多模态识图。",
            groupId = "qwen4-35b-a3b", quantization = "Q8_0",
            revision = "3491e7cd686ae33d406931faf76db98fc6cb9c06", isProjector = true,
            sha256 = "a9a7a9f782a7865bf7df063814d0c7914d4c726979c397f9bcad7bd8a79cc491",
        ),
        projector("gemma-4-e2b", "E2B", "0314792d7f1f7e229411f620751375812bb9faf2", 985654080L,
            "140be8d7849741f88c50757d529b84373ee8e27052cc2236855b537f4a8215fa"),
        projector("gemma-4-e4b", "E4B", "bfc15c382204943c3a8fff0c750b94ae2364d7a3", 990372672L,
            "ddf46c21d7078e95338cfc22306b19b276a29a5ad089023449dd54d4b6170a51"),
    )
    private fun projector(group: String, size: String, revision: String, bytes: Long, hash: String) = CatalogModel(
        id = "$group-vision", name = "Gemma 4 $size 视觉投影", repo = "unsloth/gemma-4-$size-it-GGUF",
        fileName = "mmproj-F16.gguf", sizeBytes = bytes, params = size, template = LocalChatTemplates.GEMMA4,
        minRamGb = if (size == "E2B") 8 else 12, note = "图片理解需同时安装对应聊天模型；额外占用内存。音频未接入。",
        groupId = group, quantization = "F16", revision = revision, isProjector = true, sha256 = hash,
    )
    /** Pinned cross-repo chat-model pairing for projectors hosted in a separate official repo (e.g., Qwen4). */
    private val pinnedCrossRepoModelPairs: Map<String, Pair<String, String>> = mapOf(
        "qwen4-35b-a3b-vision" to ("bartowski/Qwen4-35B-A3B-GGUF" to "beca70cfdea28322e3ed11e224848936fb0ccfc6"),
    )

    fun forModel(model: CatalogModel): CatalogModel? = projectors.firstOrNull { proj ->
        if (proj.groupId != model.groupId) return@firstOrNull false
        val crossRepo = pinnedCrossRepoModelPairs[proj.id]
        if (crossRepo != null) {
            model.repo == crossRepo.first && model.revision == crossRepo.second
        } else {
            proj.repo == model.repo && proj.revision == model.revision
        }
    }
    fun forModel(model: LocalModel): CatalogModel? = LocalModelCatalog.models.firstOrNull {
        it.id == model.catalogId || (it.fileName == File(model.path).name && it.sizeBytes == model.sizeBytes)
    }?.let(::forModel)

    fun isProjectorFile(name: String): Boolean = name.contains("mmproj", ignoreCase = true)

    /** Pairing is deterministic and pinned, shared across quantizations and survives restart. */
    fun requirePath(model: LocalModel): String {
        val projector = forModel(model) ?: error("此模型未配置本地视觉支持。请选择目录中的 Qwen4 35B-A3B 或 Gemma 4 E2B/E4B；文本模型请移除图片附件。")
        val file = File(File(model.path).parentFile, projector.storageFileName)
        check(file.isFile && file.length() == projector.sizeBytes) {
            "缺少或损坏的 ${projector.name}：请在设置 → 本地大模型下载对应 ${projector.quantization} 视觉投影（${projector.sizeBytes} bytes）。"
        }
        return file.absolutePath
    }
}
