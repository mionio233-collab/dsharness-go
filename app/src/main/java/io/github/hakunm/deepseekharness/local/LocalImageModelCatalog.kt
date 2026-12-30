package io.github.hakunm.deepseekharness.local

import android.content.Context
import java.io.File

/** 本机生图的推理参数；蒸馏模型（Turbo / SDXS）必须用 cfg=1 和极少步数。 */
data class ImageComponents(
    val clipL: String? = null,
    val clipG: String? = null,
    val vae: String? = null,
) {
    val isEmpty: Boolean get() = clipL == null && clipG == null && vae == null
}

data class LocalImageSpec(
    val steps: Int,
    val cfgScale: Float,
    /** stable-diffusion.cpp 的 sample_method_t；-1 表示用模型默认。 */
    val sampler: Int = SAMPLER_EULER_A,
    val size: Int = 512,
    val negativePrompt: String = "",
) {
    companion object {
        const val SAMPLER_EULER_A = 1
    }
}

/**
 * 可下载的本机生图模型（stable-diffusion.cpp / GGUF）。
 *
 * 元数据取自 Hugging Face /api/models/{repo}/tree/{revision}：字节数与 SHA-256 都固定到下面的
 * revision，下载后按二者校验。收录 SD1.x/SD2.x 单文件模型，以及 SDXL 拆分模型（diffusion + CLIP-L + CLIP-G + VAE）；本机构建只内置 CLIP 分词器。
 * 模型文件与聊天模型放在同一目录，但带 id 前缀，聊天模型扫描会排除它们。
 */
object LocalImageModelCatalog {
    private fun image(
        id: String, name: String, repo: String, fileName: String, revision: String,
        bytes: Long, sha256: String, params: String, ram: Int, note: String, quant: String,
        spec: LocalImageSpec,
    ) = CatalogModel(
        id = id, name = name, repo = repo, fileName = fileName, sizeBytes = bytes, params = params,
        template = LocalChatTemplates.CHATML, minRamGb = ram, note = note, groupId = id,
        quantization = quant, revision = revision, sha256 = sha256, imageSpec = spec,
    )

    private fun companion(role: String, repo: String, fileName: String, size: Long, revision: String): ImageCompanion =
        ImageCompanion(role = role, repo = repo, fileName = fileName, revision = revision, sizeBytes = size)

    private fun bundle(
        id: String, name: String, repo: String, fileName: String, revision: String,
        bytes: Long, sha256: String?, companions: List<ImageCompanion>, params: String, ram: Int,
        note: String, quant: String, spec: LocalImageSpec,
    ) = CatalogModel(
        id = id, name = name, repo = repo, fileName = fileName, sizeBytes = bytes, params = params,
        template = LocalChatTemplates.CHATML, minRamGb = ram, note = note, groupId = id,
        quantization = quant, revision = revision, sha256 = sha256, imageSpec = spec,
        imageCompanions = companions,
    )

    val models: List<CatalogModel> = listOf(
        image("sd-sdxs-512", "SDXS-512", "concedo/sdxs-512-tinySDdistilled-GGUF",
            "sdxs-512-tinySDdistilled_Q8_0.gguf", "3144d898d61492f8382ffcabec055733fc5b2a0e",
            682_847_200L, "409ab23582ee074c6b9d5395784fc0741b0599fb9d138686c69087c71678eb6a",
            "SD1.x tiny", 4, "一步出图，速度最快、体积最小；提示词遵循很弱（cfg=1，无 CFG 引导），常生成泛化画面，仅适合草图。提示词必须用英文。", "Q8_0",
            LocalImageSpec(steps = 1, cfgScale = 1f)),
        image("sd-turbo", "SD-Turbo", "Green-Sky/SD-Turbo-GGUF",
            "sd_turbo-f16-q8_0.gguf", "19a31586d02d64a73b4419bc193b3ecfaf38e1f0",
            2_023_745_376L, "d50be7655f0a554cf8041c145d88b210bd5f3c545423119dee62ae08cae51580",
            "SD2.1", 6, "Stability 蒸馏模型，4 步出图（cfg=1，无 CFG 引导），提示词遵循较弱：人物等具体主体可能被泛化；需要准确画面请用 SD 1.5。提示词必须用英文。", "Q8_0",
            LocalImageSpec(steps = 4, cfgScale = 1f)),
        image("sd-v1-5-q4", "Stable Diffusion 1.5", "second-state/stable-diffusion-v1-5-GGUF",
            "stable-diffusion-v1-5-pruned-emaonly-Q4_0.gguf", "031b5f5df991f511b3f5fa8fed6d99048ababb69",
            1_566_768_416L, "b8944e9fe0b69b36ae1b5bb0185b3a7b8ef14347fe0fa9af6c64c4829022261f",
            "SD1.5", 6, "经典 SD1.5，20 步，画面可控性好但很慢（CPU 上可能需要数分钟）。", "Q4_0",
            LocalImageSpec(steps = 20, cfgScale = 7f, negativePrompt = "lowres, blurry, bad anatomy, watermark, text")),
        image("sd-v1-5-q8", "Stable Diffusion 1.5", "second-state/stable-diffusion-v1-5-GGUF",
            "stable-diffusion-v1-5-pruned-emaonly-Q8_0.gguf", "031b5f5df991f511b3f5fa8fed6d99048ababb69",
            1_763_578_176L, "d0555243938c62faeefb4ac93f6c7a053ad373a4290c5256bce229aeb193bf94",
            "SD1.5", 6, "SD1.5 高精度量化，画质略好于 Q4_0，更占内存。", "Q8_0",
            LocalImageSpec(steps = 20, cfgScale = 7f, negativePrompt = "lowres, blurry, bad anatomy, watermark, text")),

        image("sd15-realistic-vision-v6-q4", "Realistic Vision V6.0", "second-state/Realistic_Vision_V6.0_B1-GGUF",
            "realisticVisionV60B1_v51HyperVAE-Q4_0.gguf", "81bf97de0845f1373bf99b7d9b541642deac3dab",
            1_570_410_496L, "04b3a83ff7511dca57e4733d7093f3f5eefd6dc88b1b44ed97279119ccecfa26",
            "SD1.5", 6, "写实人像微调，SD1.5 架构；20 步、CFG 7，适合人像/摄影风格。提示词用英文。", "Q4_0",
            LocalImageSpec(steps = 20, cfgScale = 7f, negativePrompt = "lowres, blurry, bad anatomy, watermark, text")),
        image("sd15-anything-v5-q4", "Anything V5", "genai-archive/anything-v5-gguf",
            "anything-v5.q4_0.gguf", "fb9a67f820cd334d9dee97ab9891da641ffcb2be",
            1_570_410_496L, "9f2facb57132e1c0714262d1d562e334d1f05da259a2a424c3c5b2ee0ae108f2",
            "SD1.5", 6, "二次元/动漫风 SD1.5 微调；20 步、CFG 7。提示词用英文。", "Q4_0",
            LocalImageSpec(steps = 20, cfgScale = 7f, negativePrompt = "lowres, blurry, bad anatomy, watermark, text")),
        image("sd15-lcm-dreamshaper-v7", "DreamShaper LCM", "Steward/lcm-dreamshaper-v7-gguf",
            "LCM_Dreamshaper_v7-f16.gguf", "ae3fa73e105d5f848a4ef122e2ce14c92123bf1a",
            2_134_675_232L, "0642060766117fdeb8cae0ccdc73ee974ac5779be1112d0a82f2b965bbd00e15",
            "SD1.5", 6, "DreamShaper 的 LCM 蒸馏版，4～8 步出图（LCM 需 CFG=1）；比 SD1.5 20 步快很多。提示词用英文。", "F16",
            LocalImageSpec(steps = 4, cfgScale = 1f)),
        image("sd21-base-q4", "Stable Diffusion 2.1", "second-state/stable-diffusion-2-1-GGUF",
            "v2-1_768-nonema-pruned-Q4_0.gguf", "27a8ead4fb622801968ea07835d9b075e32f1ee0",
            1_699_714_336L, "934c951a12233fb8c5034731372748942b503de52206b53b3666900e95db78ae",
            "SD2.1", 6, "SD 2.1 base，原生 768×768；20 步、CFG 7。提示词用英文。", "Q4_0",
            LocalImageSpec(steps = 20, cfgScale = 7f, size = 768, negativePrompt = "lowres, blurry, bad anatomy, watermark, text")),
        bundle("sdxl-turbo-q8", "SDXL-Turbo", "OlegSkutte/sdxl-turbo-GGUF",
            "sd_xl_turbo_1.0.q8_0.gguf", "62a28b8b2c3cb4bf76d9aad45a5b798047dc786c",
            4_098_988_672L, "f5659e6cdad699b1432870cc9fe811359e45c8a331687be505d0ba05c8364720",
            listOf(
                companion("clip_l", "HyperX-Sentience/SDXL-GGUF", "clip/sdxl_clip_l.safetensors", 247_324_188L, "f129031aa93c19cc656a4444734791e5fa8446de"),
                companion("clip_g", "HyperX-Sentience/SDXL-GGUF", "clip/sdxl_clip_g.safetensors", 1_389_382_202L, "f129031aa93c19cc656a4444734791e5fa8446de"),
                companion("vae", "HyperX-Sentience/SDXL-GGUF", "vae/sdxl_vae.safetensors", 167_333_134L, "f129031aa93c19cc656a4444734791e5fa8446de"),
            ),
            "SDXL", 12, "SDXL-Turbo 1 步极速模型，1024×1024；需要 CLIP-L/CLIP-G/VAE 组件。首次下载约 5.9GB，建议 12GB+ 内存。提示词用英文。", "Q8_0",
            LocalImageSpec(steps = 1, cfgScale = 1f, size = 1024)),
        bundle("sdxl-lightning-4step-q8", "SDXL-Lightning 4-Step", "OlegSkutte/SDXL-Lightning-GGUF",
            "sdxl_lightning_4step.q8_0.gguf", "b72e5532aa2e3cefbe64995b439817360e61584a",
            4_098_988_672L, "3a8b2ea93d0b0c5e72c82ed518aea715203173e2afbf8b7e47335d7f8799ef78",
            listOf(
                companion("clip_l", "HyperX-Sentience/SDXL-GGUF", "clip/sdxl_clip_l.safetensors", 247_324_188L, "f129031aa93c19cc656a4444734791e5fa8446de"),
                companion("clip_g", "HyperX-Sentience/SDXL-GGUF", "clip/sdxl_clip_g.safetensors", 1_389_382_202L, "f129031aa93c19cc656a4444734791e5fa8446de"),
                companion("vae", "HyperX-Sentience/SDXL-GGUF", "vae/sdxl_vae.safetensors", 167_333_134L, "f129031aa93c19cc656a4444734791e5fa8446de"),
            ),
            "SDXL", 12, "SDXL-Lightning 4 步版，1024×1024；需要 CLIP-L/CLIP-G/VAE 组件。质量优先于 Turbo，建议 12GB+ 内存。提示词用英文。", "Q8_0",
            LocalImageSpec(steps = 4, cfgScale = 1f, size = 1024)),
        bundle("sdxl-realvis-v5-q4", "RealVisXL V5.0", "hum-ma/SDXL-models-GGUF",
            "RealVisXL_V5.0-Q4_0.gguf", "4f226a453ab8abe3f7ebfc91b12ea2d250db638b",
            1_491_356_224L, "12d51f81039aa956ecf096d1a8b955127cf507724f8ef669aeb690c769e795f6",
            listOf(
                companion("clip_l", "hum-ma/SDXL-models-GGUF", "clip/clip_l.safetensors", 247_332_316L, "4f226a453ab8abe3f7ebfc91b12ea2d250db638b"),
                companion("clip_g", "hum-ma/SDXL-models-GGUF", "clip/clip_g.safetensors", 1_389_390_588L, "4f226a453ab8abe3f7ebfc91b12ea2d250db638b"),
                companion("vae", "hum-ma/SDXL-models-GGUF", "vae/xlVAEC_c91.safetensors", 167_333_134L, "4f226a453ab8abe3f7ebfc91b12ea2d250db638b"),
            ),
            "SDXL", 12, "RealVisXL V5.0 写实 SDXL，Q4_0；20 步、CFG 5、1024×1024。需要 CLIP-L/CLIP-G/VAE 组件。提示词用英文。", "Q4_0",
            LocalImageSpec(steps = 20, cfgScale = 5f, size = 1024, negativePrompt = "lowres, blurry, bad anatomy, watermark, text")),
    )

    fun find(id: String?): CatalogModel? = id?.let { key -> models.firstOrNull { it.id == key } }

    fun isImageModelFile(name: String): Boolean = models.any { it.storageFileName == name }

    fun file(context: Context, model: CatalogModel): File =
        File(LocalModelStore(context).modelsDir, model.storageFileName)

    fun companionStorageName(model: CatalogModel, companion: ImageCompanion): String =
        "${model.id}-${companion.storageSuffix}"

    fun companionFile(context: Context, model: CatalogModel, companion: ImageCompanion): File =
        File(LocalModelStore(context).modelsDir, companionStorageName(model, companion))

    fun components(context: Context, model: CatalogModel): ImageComponents {
        if (model.imageCompanions.isEmpty()) return ImageComponents()
        fun path(role: String): String? = model.imageCompanions.firstOrNull { it.role == role }
            ?.let { companionFile(context, model, it).absolutePath }
        return ImageComponents(
            clipL = path("clip_l"),
            clipG = path("clip_g"),
            vae = path("vae"),
        )
    }

    fun isInstalled(context: Context, model: CatalogModel): Boolean {
        if (!file(context, model).let { it.isFile && it.length() == model.sizeBytes }) return false
        return model.imageCompanions.all { companion ->
            companionFile(context, model, companion).let { it.isFile && it.length() == companion.sizeBytes }
        }
    }

    fun installed(context: Context): List<CatalogModel> = models.filter { isInstalled(context, it) }

    /** 删除已下载的生图模型文件（只限模型目录内的目录条目）。 */
    fun delete(context: Context, model: CatalogModel): Boolean {
        StableDiffusionBridge.release()
        val main = file(context, model).delete()
        model.imageCompanions.forEach { companionFile(context, model, it).delete() }
        return main
    }
}
