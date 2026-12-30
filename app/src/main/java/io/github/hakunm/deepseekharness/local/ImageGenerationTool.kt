package io.github.hakunm.deepseekharness.local

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 按目标生成图片：远端走 Images API，本机走 stable-diffusion.cpp。 */
suspend fun ImageTarget.generate(client: LocalImageClient, prompt: String): ByteArray =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        // On-device SD1.x/2.x text encoders are CLIP: they only understand English. Feeding a
        // Chinese prompt makes the model ignore the description and generate an unrelated scene,
        // so reject it with an actionable message instead of silently producing random images.
        if (this@generate is OnDeviceImageTarget && CJK.containsMatchIn(prompt)) {
            throw IllegalArgumentException(
                "本机生图模型只支持英文提示词（CLIP 文本编码器不支持中文），请用英文描述画面，例如：portrait of a young Asian woman, soft light, photorealistic. " +
                    "The on-device image model only understands English prompts.",
            )
        }
        when (val target = this@generate) {
            is RemoteImageTarget -> client.generate(target.provider, target.model.trim(), prompt.trim())
            is OnDeviceImageTarget -> StableDiffusionBridge.generatePng(target.path, target.spec, prompt, target.components)
        }
    }

private val CJK = Regex("[\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF]")

/** 取消正在进行的生图（远端请求与本机推理都会停止）。 */
fun cancelImageGeneration(client: LocalImageClient) {
    client.cancel()
    StableDiffusionBridge.cancel()
}

/** Tool-only image generation; it never changes the active conversation model. */
class ImageGenerationTool(
    private val client: LocalImageClient,
    private val target: ImageTarget,
    context: Context,
) : LocalTool {
    private val store = LocalAttachmentStore(context)
    override val name = LocalTaskScope.imageTool
    override val description = "使用已配置的图片模型生成图片；仅在用户明确需要图片时调用。本机生图模型的 prompt 必须是英文：先把画面翻译成简洁英文再调用（中文提示会被 CLIP 忽略并生成无关画面）。"
    override val parametersJson = """{"type":"object","properties":{"prompt":{"type":"string","description":"英文图片描述（必须英文；本机 CLIP 不支持中文）"},"filename":{"type":"string","description":"保存文件名，例如 portrait.png"}},"required":["prompt"]}"""

    override suspend fun execute(argumentsJson: String): String {
        val args = Json.parseToJsonElement(argumentsJson).jsonObject
        val prompt = args["prompt"]?.jsonPrimitive?.content.orEmpty()
        require(prompt.isNotBlank()) { "图片描述不能为空" }
        val requestedName = args["filename"]?.jsonPrimitive?.contentOrNull
        // Keeps the chosen target visible in logcat so a report about "the API model was used"
        // can be checked against the actual Settings → Multimodal resolution.
        if (io.github.hakunm.deepseekharness.BuildConfig.DEBUG) {
            android.util.Log.i("DshImage", "generate_image target=${target.label} prompt=${prompt.take(80)}")
        }
        val bytes = target.generate(client, prompt)
        val attachment = store.saveGeneratedImage(bytes, requestedName)
        return "image_generated_json:" + Json.encodeToString(LocalAttachment.serializer(), attachment)
    }
}
