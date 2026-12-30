package io.github.hakunm.deepseekharness.plugins

import io.github.hakunm.deepseekharness.shared.design.GlassPluginOverride
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.security.MessageDigest

/** Portable, data-only extension contract. Unknown fields fail closed instead of being executed. */
@Serializable
data class GoPlugin(
    val id: String,
    val name: String,
    val version: Int = 1,
    val author: String,
    val description: String = "",
    val minAppVersion: Int = 10007,
    val theme: GoTheme? = null,
    val background: GoBackground? = null,
    val pet: GoPet? = null,
    val instructions: String? = null,
    val schemaVersion: Int = 1,
    val thinking: GoThinkingStatus? = null,
    val sourceUrl: String? = null,
    val licenseNotice: String? = null,
    /** schemaVersion = 2: custom Liquid Glass optical material preset (refraction, frost, rim highlight). */
    val glassPreset: GoGlassPreset? = null,
    /** schemaVersion = 2: quick-action prompt capsules displayed above the Composer. */
    val composerChips: List<GoComposerChip>? = null,
) {
    fun capabilities(): List<String> = buildList {
        if (theme != null) add("主题")
        if (glassPreset != null) add("液态玻璃材质")
        if (background != null) add("聊天背景")
        if (pet != null) add("互动宠物")
        if (pet?.showDeepSeekBalance == true) add("DeepSeek 余额（使用本机密钥）")
        if (instructions != null) add("本机 AI 技能")
        if (thinking != null) add("思考状态")
        if (!composerChips.isNullOrEmpty()) add("输入栏快捷胶囊")
    }
}

/**
 * schemaVersion = 2 Liquid Glass preset contract.
 * Controls refractive index (refraction/ior), frost blur, specular rim highlight colors,
 * and clear/tinted glass body tinting across Android AGSL and future iOS SwiftUI.
 */
@Serializable
data class GoGlassPreset(
    val variant: String = "clear",
    val ior: Float? = null,
    val refraction: Float? = null,
    val frost: Float? = null,
    val blurDp: Float? = null,
    val bevelDp: Float? = null,
    val dispersion: Float? = null,
    val specular: Float? = null,
    val rimLight: String? = null,
    val rimDark: String? = null,
    val rimOpacity: Float? = null,
    val tintLight: String? = null,
    val tintDark: String? = null,
    val tintAlpha: Float? = null,
    val saturation: Float? = null,
) {
    fun toSharedOverride(): GlassPluginOverride = GlassPluginOverride(
        variant = when (variant.lowercase()) {
            "tinted" -> GlassVariant.TINTED
            else -> GlassVariant.CLEAR
        },
        ior = ior,
        refraction = refraction,
        frost = frost,
        blurDp = blurDp,
        bevelDp = bevelDp,
        dispersion = dispersion,
        specular = specular,
        rimLightHex = rimLight,
        rimDarkHex = rimDark,
        rimOpacity = rimOpacity,
        tintLightHex = tintLight,
        tintDarkHex = tintDark,
        tintAlpha = tintAlpha,
        saturation = saturation,
    )
}

@Serializable
data class GoComposerChip(
    val label: String,
    val prompt: String,
    val icon: String? = null,
)

/** A local sprite atlas replaces only the running-turn indicator, never model reasoning. */
@Serializable data class GoThinkingStatus(
    val imageBase64: String,
    val columns: Int,
    val rows: Int,
    val frameDurations: List<Int>,
    val labelTemplate: String,
    val sizeDp: Int = 80,
) {
    fun label(duration: String): String = labelTemplate.replace("{duration}", duration)
    fun frameAt(elapsedMillis: Long): Int {
        var remaining = Math.floorMod(elapsedMillis, frameDurations.sum().toLong())
        frameDurations.forEachIndexed { index, duration ->
            if (remaining < duration) return index
            remaining -= duration
        }
        return 0
    }
}

@Serializable data class GoTheme(val lightAccent: String, val darkAccent: String)
@Serializable data class GoBackground(
    val lightColor: String = "#EEF5FF", val darkColor: String = "#172235",
    val imageBase64: String? = null, val imageBase64Dark: String? = null,
    val opacity: Float = 0.15f, val motion: String? = null,
    val allowLocalMedia: Boolean = false,
)
@Serializable data class GoPet(
    val idle: List<String> = listOf("🐱"),
    val working: List<String> = listOf("🐱", "💭"),
    val tapped: List<String> = listOf("😺", "💕"),
    val imageBase64: String? = null,
    val sizeDp: Int = 64, val frameMillis: Int = 700,
    val spriteSheet: GoSpriteSheet? = null,
    val showDeepSeekBalance: Boolean = false,
    /** schemaVersion = 2: bundled multi-state pixel pet pack id under assets/pets/<packAsset>/pack.json. */
    val packAsset: String? = null,
    /** schemaVersion = 2: allows toggling "App 外显示" system floating desktop overlay. */
    val supportsDesktopOverlay: Boolean = false,
)

@Serializable data class GoSpriteTrack(val row: Int, val durations: List<Int>)
@Serializable data class GoSpriteSheet(
    val columns: Int, val rows: Int,
    val idle: GoSpriteTrack, val working: GoSpriteTrack, val tapped: GoSpriteTrack,
)

object GoPluginFormat {
    const val MAX_BYTES = 4 * 1024 * 1024
    val json = Json { encodeDefaults = true; prettyPrint = true }
    private val idPattern = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
    private val colorPattern = Regex("#[0-9a-fA-F]{6}")
    fun decode(text: String, appVersion: Int = io.github.hakunm.deepseekharness.BuildConfig.VERSION_CODE): GoPlugin {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "插件包超过 4 MB" }
        val p = json.decodeFromString<GoPlugin>(text)
        require(p.schemaVersion in 1..2) { "不支持此插件协议版本（仅支持 schemaVersion 1–2）" }
        require(p.id.length <= 100 && idPattern.matches(p.id)) { "插件 ID 应为小写域名式名称，例如 my.cat" }
        require(p.version > 0 && p.minAppVersion in 1..appVersion) { "插件需要更新版本的 App，或版本号无效" }
        require(p.name.isNotBlank() && p.name.length <= 80) { "名称需为 1–80 个字符" }
        require(p.author.isNotBlank() && p.author.length <= 100) { "作者需为 1–100 个字符" }
        require(p.description.length <= 2000) { "描述过长" }
        p.sourceUrl?.let { require(it.length <= 500 && java.net.URI(it).let { u -> u.scheme == "https" && !u.host.isNullOrBlank() && u.userInfo == null }) { "来源须为 HTTPS 地址" } }
        require((p.licenseNotice?.length ?: 0) <= 30000) { "许可说明过长" }
        require(p.capabilities().isNotEmpty()) { "插件必须包含至少一种扩展能力" }
        p.thinking?.let { thinking ->
            require(p.minAppVersion >= 10010) { "思考状态插件需要 App 1.0.10 或更新版本" }
            val maxGridSide = if (p.minAppVersion >= 10011) 16 else 8
            val minFrameMillis = if (p.minAppVersion >= 10011) 30 else 60
            require(thinking.columns in 1..maxGridSide && thinking.rows in 1..maxGridSide &&
                thinking.frameDurations.size in 2..(thinking.columns * thinking.rows) &&
                thinking.frameDurations.all { it in minFrameMillis..2000 } && thinking.sizeDp in 48..120) { "思考动画网格、帧时长或尺寸无效" }
            require(thinking.imageBase64.isNotEmpty() && thinking.imageBase64.length <= 3 * 1024 * 1024) { "思考动画图片编码需为 1–3 MB" }
            require(thinking.labelTemplate.length in 1..120 &&
                thinking.labelTemplate.windowed(10).count { it == "{duration}" } == 1 &&
                thinking.labelTemplate.none { it.isISOControl() }) { "思考文案需包含一次 {duration}，且不含控制字符" }
        }
        p.theme?.let { require(colorPattern.matches(it.lightAccent) && colorPattern.matches(it.darkAccent)) { "主题颜色需为 #RRGGBB" } }
        p.background?.let {
            require(colorPattern.matches(it.lightColor) && colorPattern.matches(it.darkColor)) { "背景颜色需为 #RRGGBB" }
            require(it.opacity.isFinite() && it.opacity in 0f..0.4f) { "背景图片透明度需为 0–0.4" }
            require(it.motion == null || it.motion in setOf("none", "rain", "bubbles", "scan", "drift")) { "动态主题效果无效" }
        }
        p.pet?.let { pet ->
            pet.spriteSheet?.let { sheet ->
                require(pet.imageBase64 != null && sheet.columns in 1..16 && sheet.rows in 1..16) { "精灵图需要图片及有效网格" }
                listOf(sheet.idle, sheet.working, sheet.tapped).forEach { track ->
                    require(track.row in 0 until sheet.rows && track.durations.size in 1..sheet.columns && track.durations.all { it in 40..5000 }) { "精灵动画帧或时长无效" }
                }
            }
            require(pet.sizeDp in 40..120 && pet.frameMillis in 200..5000) { "宠物尺寸或动画速度超出范围" }
            pet.packAsset?.let { asset ->
                require(Regex("[a-z0-9][a-z0-9-]{1,40}").matches(asset)) { "宠物素材包 ID 格式无效" }
            }
            listOf(pet.idle, pet.working, pet.tapped).forEach { frames ->
                require(frames.size in 1..16 && frames.all { it.isNotBlank() && it.length <= 16 && !it.contains('\n') }) { "每种宠物状态需有 1–16 个短字符动画帧" }
            }
        }
        p.instructions?.let { require(it.isNotBlank() && it.length <= 12000) { "技能内容需为 1–12000 个字符" } }
        p.glassPreset?.let { g ->
            require(p.schemaVersion >= 2) { "自定义玻璃材质预设需要 schemaVersion = 2" }
            require(g.variant in setOf("clear", "tinted")) { "玻璃材质变体须为 clear 或 tinted" }
            g.ior?.let { require(it.isFinite() && it in 1.0f..2.0f) { "折射率 ior 需在 1.0–2.0 之间" } }
            g.refraction?.let { require(it.isFinite() && it in 0f..1f) { "折射强度需在 0–1 之间" } }
            g.frost?.let { require(it.isFinite() && it in 0f..1f) { "磨砂强度需在 0–1 之间" } }
            g.blurDp?.let { require(it.isFinite() && it in 0f..48f) { "模糊半径 blurDp 需在 0–48 之间" } }
            g.bevelDp?.let { require(it.isFinite() && it in 2f..28f) { "边缘倒角 bevelDp 需在 2–28 之间" } }
            g.dispersion?.let { require(it.isFinite() && it in 0f..0.05f) { "色散强度需在 0–0.05 之间" } }
            g.specular?.let { require(it.isFinite() && it in 0f..1f) { "高光强度需在 0–1 之间" } }
            g.rimOpacity?.let { require(it.isFinite() && it in 0f..1f) { "边缘高光不透明度需在 0–1 之间" } }
            g.tintAlpha?.let { require(it.isFinite() && it in 0.15f..0.95f) { "玻璃着色透明度需在 0.15–0.95 之间" } }
            g.saturation?.let { require(it.isFinite() && it in 0.6f..2.0f) { "饱和度增益需在 0.6–2.0 之间" } }
            listOfNotNull(g.rimLight, g.rimDark, g.tintLight, g.tintDark).forEach { hex ->
                require(colorPattern.matches(hex)) { "玻璃高光或底色需为 #RRGGBB" }
            }
        }
        p.composerChips?.let { chips ->
            require(p.schemaVersion >= 2) { "输入栏快捷胶囊需要 schemaVersion = 2" }
            require(chips.size in 1..8) { "快捷胶囊数量需为 1–8 个" }
            val allowedIcons = setOf("sparkle", "code", "terminal", "search", "summary", "translate", "fix", "plan")
            chips.forEach { chip ->
                require(chip.label.isNotBlank() && chip.label.length <= 24 && !chip.label.contains('\n')) { "胶囊标题需为 1–24 个单行字符" }
                require(chip.prompt.isNotBlank() && chip.prompt.length <= 2000) { "胶囊提示词需为 1–2000 个字符" }
                require(chip.icon == null || chip.icon in allowedIcons) { "不支持的胶囊图标" }
            }
        }
        return p
    }
    fun encode(plugin: GoPlugin): String = json.encodeToString(plugin)
    fun read(input: InputStream, limit: Int = MAX_BYTES): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, limit + 1 - output.size()))
            if (count < 0) break
            output.write(buffer, 0, count)
            require(output.size() <= limit) { "文件超过大小限制" }
        }
        return output.toByteArray()
    }
    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
