package io.github.hakunm.deepseekharness.local

/**
 * 可下载的 GGUF 文本对话模型目录；同一模型可有多种量化。
 *
 * 模型权重的官方源是 Hugging Face（llama.cpp 生态的标准分发渠道），
 * 中国大陆可走魔搭 ModelScope 或 hf-mirror 镜像，见 [ModelDownloadSource] 与 [ModelSourceRegistry]；
 * 推理引擎 llama.cpp 本身在 GitHub（ggerganov/llama.cpp）。
 * 每个条目里的 [CatalogModel.sizeBytes] 与仓库实际字节数一致，下载后用于完整性校验。
 */
/** Extra file used by a multi-component image model (SDXL: CLIP-L / CLIP-G / VAE). */
data class ImageCompanion(
    val role: String,
    val repo: String,
    val fileName: String,
    val revision: String = "main",
    val sizeBytes: Long,
    val sha256: String? = null,
) {
    val storageSuffix: String get() = "$role-${fileName.substringAfterLast('/')}"
    val huggingFaceUrl: String get() = "https://huggingface.co/$repo/resolve/$revision/$fileName"
    val mirrorUrl: String get() = "https://hf-mirror.com/$repo/resolve/$revision/$fileName"
    fun urlFor(source: ModelDownloadSource): String? = when (source) {
        ModelDownloadSource.HuggingFace -> huggingFaceUrl
        ModelDownloadSource.Mirror -> mirrorUrl
        ModelDownloadSource.ModelScope -> null
    }
}

data class CatalogModel(
    val id: String,
    /** 展示名，例如 “Qwen3 1.7B” */
    val name: String,
    /** 模型仓库，例如 “unsloth/Qwen3-1.7B-GGUF” */
    val repo: String,
    /** 仓库内的 GGUF 文件名 */
    val fileName: String,
    /** 精确字节数，用于下载完成后的完整性校验 */
    val sizeBytes: Long,
    /** 参数量，用于界面展示 */
    val params: String,
    /** 对话模板标识，见 [LocalChatTemplates] */
    val template: String,
    /** 设备总内存的粗略估计，非运行保证；另需上下文/KV 缓存与系统空间。 */
    val minRamGb: Int,
    /** 中文能力说明 */
    val note: String,
    val groupId: String = id,
    val quantization: String = "Q4_K_M",
    /** New entries pin verified metadata; legacy URLs stay unchanged for resume compatibility. */
    val revision: String = "main",
    val unavailableReason: String? = null,
    val isProjector: Boolean = false,
    val sha256: String? = null,
    /** 非空表示这是本机生图模型（stable-diffusion.cpp），不是聊天模型。 */
    val imageSpec: LocalImageSpec? = null,
    /** SDXL 等拆分模型：主文件之外还需要 CLIP/VAE 组件。 */
    val imageCompanions: List<ImageCompanion> = emptyList(),
) {
    val isImageModel: Boolean get() = imageSpec != null
    // Projectors / image models in different repositories often have the same filename.
    val storageFileName: String get() = if (isProjector || isImageModel) "$id-$fileName" else fileName
    val familyName: String get() = when {
        name.startsWith("DeepSeek", true) -> "DeepSeek"
        name.startsWith("Qwen", true) -> "Qwen"
        name.startsWith("Gemma", true) -> "Gemma"
        name.contains("Llama", true) -> "Llama"
        name.startsWith("SmolLM", true) -> "SmolLM"
        name.startsWith("Phi", true) -> "Phi"
        name.startsWith("Mistral", true) -> "Mistral"
        else -> name.substringBefore(' ')
    }
    /** 官方直链：https://huggingface.co/{repo}/resolve/{revision}/{fileName} */
    val url: String get() = "https://huggingface.co/$repo/resolve/$revision/$fileName"

    /** 国内镜像直链（huggingface.co → hf-mirror.com），任意 HF 仓库都可用。 */
    val mirrorUrl: String get() = "https://hf-mirror.com/$repo/resolve/$revision/$fileName"

    /** 魔搭 ModelScope 同名仓库直链（国内 CDN）。仅 [ModelSourceRegistry.modelScope] 内的条目有效。 */
    val modelScopeUrl: String? get() = if (id in ModelSourceRegistry.modelScope) {
        "https://www.modelscope.cn/models/$repo/resolve/master/$fileName"
    } else null

    /** 下载后用于校验的 SHA-256：目录里显式填写的优先，否则取登记表。 */
    val expectedSha256: String? get() = sha256 ?: ModelSourceRegistry.sha256[id]

    /** 该模型可用的全部下载源：始终含官方源，另含至少一个中国大陆可用的源。 */
    val sources: List<ModelDownloadSource> get() = ModelDownloadSource.entries.filter { urlFor(it) != null }

    fun urlFor(source: ModelDownloadSource): String? = when (source) {
        ModelDownloadSource.HuggingFace -> url
        ModelDownloadSource.Mirror -> mirrorUrl
        ModelDownloadSource.ModelScope -> modelScopeUrl
    }

    /** 实际尝试顺序：用户首选的源在前，其余按「魔搭 → hf-mirror → 官方」依次兜底。 */
    fun downloadOrder(preferred: ModelDownloadSource): List<ModelDownloadSource> {
        val available = sources
        return (listOf(preferred) + ModelDownloadSource.fallbackOrder).distinct().filter { it in available }
    }

    /** 去掉扩展名的显示用文件名。 */
    val displayFileName: String get() = fileName

    /** Main file plus all component files; used only for image bundles. */
    val totalDownloadBytes: Long get() = sizeBytes + imageCompanions.sumOf { it.sizeBytes }
}

/**
 * 各模型家族的对话模板。
 *
 * 用错模板会导致模型输出乱码或停不下来，因此下载时按目录写死，
 * 手动导入的文件则按文件名猜测（见 [guessFromFileName]）。
 */
object LocalChatTemplates {
    /** Qwen / SmolLM 系列：`<|im_start|>role ... <|im_end|>` */
    const val CHATML = "chatml"
    /** Llama 3.x：`<|start_header_id|>role<|end_header_id|>` */
    const val LLAMA3 = "llama3"
    /** Gemma：`<start_of_turn>role ... <end_of_turn>`，无 system 角色 */
    const val GEMMA = "gemma"
    /** Phi-3/3.5：`<|role|> ... <|end|>` */
    const val PHI3 = "phi3"
    const val PHI4 = "phi4"
    const val GEMMA4 = "gemma4"
    const val QWEN35 = "qwen35"
    const val SMOLLM3 = "smollm3"
    const val DEEPSEEK_R1 = "deepseek-r1"
    const val MISTRAL = "mistral"

    /** 手动导入的 .gguf 按文件名推断模板；识别不出时退回 ChatML。 */
    fun guessFromFileName(fileName: String): String {
        val lower = fileName.lowercase(java.util.Locale.ROOT)
        return when {
            "gemma-4" in lower -> GEMMA4
            "qwen3.5" in lower -> QWEN35
            "smollm3" in lower -> SMOLLM3
            "deepseek-r1" in lower -> DEEPSEEK_R1
            "mistral" in lower -> MISTRAL
            "phi-4" in lower -> PHI4
            "llama-3" in lower || "llama3" in lower -> LLAMA3
            "gemma" in lower -> GEMMA
            "phi-3" in lower || "phi3" in lower -> PHI3
            else -> CHATML
        }
    }
}

/** 本地模型的三个栏目。 */
enum class LocalModelKind {
    /** 纯文本对话模型（llama.cpp）。 */
    Language,
    /** 可配对视觉投影（mmproj）理解图片的对话模型。 */
    Vision,
    /** 本机生图模型（stable-diffusion.cpp）。 */
    Image,
}

object LocalModelCatalog {

    fun kindOf(model: CatalogModel): LocalModelKind = when {
        model.isImageModel -> LocalModelKind.Image
        model.isProjector || LocalVisionCatalog.forModel(model) != null -> LocalModelKind.Vision
        else -> LocalModelKind.Language
    }

    /**
     * 按家族 → 模型组 → 量化分组的目录。
     * @param kind 只返回该栏目的模型；null 表示全部聊天模型（语言 + 视觉）。
     */
    fun families(
        query: String = "",
        smallOnly: Boolean = false,
        kind: LocalModelKind? = null,
    ): Map<String, Map<String, List<CatalogModel>>> {
        val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        return models.filter { model ->
            (kind == null || kindOf(model) == kind) &&
            (!smallOnly || model.sizeBytes <= 2L * 1024 * 1024 * 1024) && terms.all {
                "${model.familyName} 模型 ${model.name} ${model.repo} ${model.quantization} ${model.note}".contains(it, true)
            }
        }.groupBy { it.familyName }.mapValues { (_, variants) -> variants.groupBy { it.groupId } }
    }

    /**
     * 目录条目，按体积从小到大排列（方便低配机型从上往下选）。
     * 所有条目均已核对 Hugging Face 仓库的实际文件名与字节数。
     */
    private val legacyModels: List<CatalogModel> = listOf(
        CatalogModel(
            id = "qwen3-0.6b",
            name = "Qwen3 0.6B",
            repo = "unsloth/Qwen3-0.6B-GGUF",
            fileName = "Qwen3-0.6B-Q4_K_M.gguf",
            sizeBytes = 396_705_472L,
            params = "0.6B",
            template = LocalChatTemplates.CHATML,
            minRamGb = 3,
            note = "阿里通义千问小尺寸模型，适合简单中文任务",
        ),
        CatalogModel(
            id = "qwen2.5-0.5b",
            name = "Qwen2.5 0.5B Instruct",
            repo = "bartowski/Qwen2.5-0.5B-Instruct-GGUF",
            fileName = "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            sizeBytes = 397_808_192L,
            params = "0.5B",
            template = LocalChatTemplates.CHATML,
            minRamGb = 3,
            note = "Qwen2.5 小尺寸版，适合简单问答",
        ),
        CatalogModel(
            id = "gemma-3-1b",
            name = "Gemma 3 1B Instruct",
            repo = "unsloth/gemma-3-1b-it-GGUF",
            fileName = "gemma-3-1b-it-Q4_K_M.gguf",
            sizeBytes = 806_058_272L,
            params = "1B",
            template = LocalChatTemplates.GEMMA,
            minRamGb = 4,
            note = "Google 出品，支持多语言，综合能力均衡",
        ),
        CatalogModel(
            id = "llama-3.2-1b",
            name = "Llama 3.2 1B Instruct",
            repo = "bartowski/Llama-3.2-1B-Instruct-GGUF",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeBytes = 807_694_464L,
            params = "1B",
            template = LocalChatTemplates.LLAMA3,
            minRamGb = 4,
            note = "Meta 出品，英文对话流畅，手机端经典选择",
        ),
        CatalogModel(
            id = "qwen2.5-coder-1.5b",
            name = "Qwen2.5 Coder 1.5B",
            repo = "bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF",
            fileName = "Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            sizeBytes = 986_048_800L,
            params = "1.5B",
            template = LocalChatTemplates.CHATML,
            minRamGb = 4,
            note = "代码补全与解释专用，适合写脚本和小工具",
        ),
        CatalogModel(
            id = "smollm2-1.7b",
            name = "SmolLM2 1.7B Instruct",
            repo = "bartowski/SmolLM2-1.7B-Instruct-GGUF",
            fileName = "SmolLM2-1.7B-Instruct-Q4_K_M.gguf",
            sizeBytes = 1_055_609_824L,
            params = "1.7B",
            template = LocalChatTemplates.CHATML,
            minRamGb = 4,
            note = "Hugging Face 官方端侧模型，英文写作与总结见长",
        ),
        CatalogModel(
            id = "qwen3-1.7b",
            name = "Qwen3 1.7B",
            repo = "unsloth/Qwen3-1.7B-GGUF",
            fileName = "Qwen3-1.7B-Q4_K_M.gguf",
            sizeBytes = 1_107_409_472L,
            params = "1.7B",
            template = LocalChatTemplates.CHATML,
            minRamGb = 6,
            note = "中文能力突出的中端选择，兼顾速度与质量",
        ),
        CatalogModel(
            id = "qwen2.5-1.5b",
            name = "Qwen2.5 1.5B Instruct",
            repo = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            sizeBytes = 1_117_320_736L,
            params = "1.5B",
            template = LocalChatTemplates.CHATML,
            minRamGb = 6,
            note = "通义官方量化版，中文稳定，适合日常对话",
        ),
        CatalogModel(
            id = "gemma-2-2b",
            name = "Gemma 2 2B Instruct",
            repo = "bartowski/gemma-2-2b-it-GGUF",
            fileName = "gemma-2-2b-it-Q4_K_M.gguf",
            sizeBytes = 1_708_582_752L,
            params = "2B",
            template = LocalChatTemplates.GEMMA,
            minRamGb = 6,
            note = "Google Gemma 2，英文推理与创作能力较强",
        ),
        CatalogModel(
            id = "qwen2.5-3b",
            name = "Qwen2.5 3B Instruct",
            repo = "bartowski/Qwen2.5-3B-Instruct-GGUF",
            fileName = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            sizeBytes = 1_929_903_264L,
            params = "3B",
            template = LocalChatTemplates.CHATML,
            minRamGb = 8,
            note = "通义 Qwen2.5 中等尺寸中文模型",
        ),
        CatalogModel(
            id = "llama-3.2-3b",
            name = "Llama 3.2 3B Instruct",
            repo = "bartowski/Llama-3.2-3B-Instruct-GGUF",
            fileName = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            sizeBytes = 2_019_377_696L,
            params = "3B",
            template = LocalChatTemplates.LLAMA3,
            minRamGb = 8,
            note = "Meta 出品，偏重英文对话与推理",
        ),
        CatalogModel(
            id = "phi-3.5-mini",
            name = "Phi-3.5 Mini Instruct",
            repo = "bartowski/Phi-3.5-mini-instruct-GGUF",
            fileName = "Phi-3.5-mini-instruct-Q4_K_M.gguf",
            sizeBytes = 2_393_232_672L,
            params = "3.8B",
            template = LocalChatTemplates.PHI3,
            minRamGb = 8,
            note = "微软 Phi 系列，偏重英文与逻辑任务",
        ),
    )

    val models: List<CatalogModel> = (legacyModels + ExpandedLocalModels.models).sortedBy { it.sizeBytes }

    fun find(id: String?): CatalogModel? = id?.let { key -> models.firstOrNull { it.id == key } }
}
