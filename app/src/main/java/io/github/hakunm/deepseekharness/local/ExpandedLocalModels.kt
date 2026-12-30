package io.github.hakunm.deepseekharness.local

/** HF /api/models/{repo}?blobs=true verified metadata. Only complete text GGUFs;
 * no mmproj, MTP, split shards or auxiliary models. Revisions pin the verified files.
 * Keep IDs stable: persisted downloads and installed model records refer to them.
 */
internal object ExpandedLocalModels {
    private fun family(
        id: String, name: String, repo: String, stem: String, revision: String,
        params: String, template: String, ram: Int, note: String,
        q3: Long, q4: Long, q5: Long, iq2: Long? = null,
    ): List<CatalogModel> = buildList {
        val sizes = linkedMapOf("Q3_K_M" to q3, "Q4_K_M" to q4, "Q5_K_M" to q5)
        if (iq2 != null) sizes["UD-IQ2_M"] = iq2
        sizes.forEach { (quant, bytes) ->
            add(CatalogModel(
                id = "$id-${quant.lowercase(java.util.Locale.ROOT)}", name = name,
                repo = repo, fileName = "$stem-$quant.gguf", sizeBytes = bytes,
                params = params, template = template, minRamGb = ram, note = note,
                groupId = id, quantization = quant, revision = revision,
            ))
        }
    }

    val models: List<CatalogModel> = buildList {
        // Qwen4 35B-A3B (MoE, 3B active, 1M context, single-file verified GGUFs)
        listOf(
            Triple("IQ2_XS", 23_586_042_144L, 24),
            Triple("Q3_K_M", 29_715_747_104L, 32),
            Triple("Q4_K_M", 37_308_182_816L, 40),
        ).forEach { (quant, bytes, ram) ->
            add(CatalogModel(
                id = "qwen4-35b-a3b-${quant.lowercase(java.util.Locale.ROOT)}",
                name = "Qwen4 35B-A3B (MoE)",
                repo = "bartowski/Qwen4-35B-A3B-GGUF",
                fileName = "Qwen4-35B-A3B-$quant.gguf",
                sizeBytes = bytes,
                params = "35B-A3B",
                template = LocalChatTemplates.QWEN35,
                minRamGb = ram,
                note = "最新通义千问 Qwen4 旗舰开源 MoE（激活 3B、原生 1M 上下文）；适合大内存设备。",
                groupId = "qwen4-35b-a3b",
                quantization = quant,
                revision = "beca70cfdea28322e3ed11e224848936fb0ccfc6",
            ))
        }
        addAll(family("gemma-4-e2b", "Gemma 4 E2B Instruct", "unsloth/gemma-4-E2B-it-GGUF",
            "gemma-4-E2B-it", "0314792d7f1f7e229411f620751375812bb9faf2", "E2B", LocalChatTemplates.GEMMA4, 8,
            "Gemma 4 有效参数系列；安装对应 F16 视觉投影后支持图片理解，音频未接入。", 2536786016, 3106738272, 3356037216, 2290860128))
        addAll(family("gemma-4-e4b", "Gemma 4 E4B Instruct", "unsloth/gemma-4-E4B-it-GGUF",
            "gemma-4-E4B-it", "bfc15c382204943c3a8fff0c750b94ae2364d7a3", "E4B", LocalChatTemplates.GEMMA4, 12,
            "Gemma 4 有效参数系列；支持配对 F16 视觉投影，图片理解需额外内存。", 4058137728, 4977171584, 5481798784, 3545083008))
        addAll(family("qwen3.5-0.8b", "Qwen3.5 0.8B", "unsloth/Qwen3.5-0.8B-GGUF",
            "Qwen3.5-0.8B", "6ab461498e2023f6e3c1baea90a8f0fe38ab64d0", "0.8B", LocalChatTemplates.QWEN35, 4,
            "较新的小型通义模型；文本模式，默认关闭思考。", 470167808, 532517120, 590057728))
        addAll(family("qwen3.5-2b", "Qwen3.5 2B", "unsloth/Qwen3.5-2B-GGUF",
            "Qwen3.5-2B", "f6d5376be1edb4d416d56da11e5397a961aca8ae", "2B", LocalChatTemplates.QWEN35, 6,
            "中文与多语言文本对话，默认关闭思考。", 1107149056, 1280835840, 1435238656))
        addAll(family("qwen3.5-4b", "Qwen3.5 4B", "unsloth/Qwen3.5-4B-GGUF",
            "Qwen3.5-4B", "e87f176479d0855a907a41277aca2f8ee7a09523", "4B", LocalChatTemplates.QWEN35, 8,
            "更大的通义文本模型；长上下文会增加内存占用。", 2293388448, 2740937888, 3143656608))
        addAll(family("qwen3-4b", "Qwen3 4B", "unsloth/Qwen3-4B-GGUF",
            "Qwen3-4B", "22c9fc8a8c7700b76a1789366280a6a5a1ad1120", "4B", LocalChatTemplates.CHATML, 8,
            "通义 Qwen3；可能输出思考过程并消耗更多上下文。", 2075618592, 2497281312, 2889514272))
        addAll(family("gemma-3-4b", "Gemma 3 4B Instruct", "unsloth/gemma-3-4b-it-GGUF",
            "gemma-3-4b-it", "5a3566e716d80f709ed7b79817eaf7733d2a1fce", "4B", LocalChatTemplates.GEMMA, 8,
            "Google 多语言模型；当前仅文本，不下载 mmproj。", 2098459776, 2489894016, 2829698176))
        addAll(family("smollm2-135m", "SmolLM2 135M Instruct", "bartowski/SmolLM2-135M-Instruct-GGUF",
            "SmolLM2-135M-Instruct", "09816acd5d99df7be770d85ea30822623dab342c", "135M", LocalChatTemplates.CHATML, 2,
            "极小英文模型，适合体验本地推理，知识与中文能力有限。", 93510496, 105454432, 112103776))
        addAll(family("smollm2-360m", "SmolLM2 360M Instruct", "bartowski/SmolLM2-360M-Instruct-GGUF",
            "SmolLM2-360M-Instruct", "7be6f65f1db715fe5dc5a4634c0d459b4eed42ec", "360M", LocalChatTemplates.CHATML, 3,
            "轻量英文模型，适合简单文本任务。", 234686880, 270590880, 289944480))
        addAll(family("smollm3-3b", "SmolLM3 3B", "unsloth/SmolLM3-3B-GGUF",
            "SmolLM3-3B", "a7bc17204c8a326d6bd6e466e076959eddae2025", "3B", LocalChatTemplates.SMOLLM3, 8,
            "Hugging Face 多语言文本模型，使用非思考模式。", 1571070496, 1915306528, 2213757472))
        addAll(family("deepseek-r1-qwen-1.5b", "DeepSeek R1 Distill Qwen 1.5B", "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
            "DeepSeek-R1-Distill-Qwen-1.5B", "9cc28b17e86fa2415fcb070f8ee5ec27c965aa61", "1.5B", LocalChatTemplates.DEEPSEEK_R1, 6,
            "真实 R1 蒸馏模型（非完整 DeepSeek R1）；推理可能较长。", 924456032, 1117320800, 1285494368))
        addAll(family("deepseek-r1-qwen-7b", "DeepSeek R1 Distill Qwen 7B", "bartowski/DeepSeek-R1-Distill-Qwen-7B-GGUF",
            "DeepSeek-R1-Distill-Qwen-7B", "361004151d4f4f6b446dc5e6d46fbf4422a80d5f", "7B", LocalChatTemplates.DEEPSEEK_R1, 12,
            "较大 R1 蒸馏模型；手机 CPU 推理可能很慢。", 3808391136, 4683073504, 5444831200))
        addAll(family("phi-4-mini", "Phi 4 Mini Instruct", "unsloth/Phi-4-mini-instruct-GGUF",
            "Phi-4-mini-instruct", "78eb92a46fc37e6b524df991ed9aca9bc6aa7b80", "3.8B", LocalChatTemplates.PHI4, 8,
            "微软 Phi 4 Mini；文本对话与逻辑任务。", 2117532640, 2491874272, 2848127968))
        addAll(family("mistral-7b-v0.3", "Mistral 7B Instruct v0.3", "bartowski/Mistral-7B-Instruct-v0.3-GGUF",
            "Mistral-7B-Instruct-v0.3", "61fd4167fff3ab01ee1cfe0da183fa27a944db48", "7B", LocalChatTemplates.MISTRAL, 12,
            "较大英文通用模型；手机 CPU 推理可能很慢。", 3522941152, 4372812000, 5136175328))
    }
}
