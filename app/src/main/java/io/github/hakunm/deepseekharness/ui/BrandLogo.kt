package io.github.hakunm.deepseekharness.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.net.URI
import java.util.Locale

internal enum class Brand(
    @DrawableRes val drawable: Int?,
    val displayName: String,
    val monochrome: Boolean = false,
    val monogram: String? = null,
    val monogramBgHex: Long = 0xFF3B82F6L,
) {
    DeepSeek(R.drawable.brand_deepseek, "DeepSeek"),
    OpenAI(R.drawable.brand_openai, "OpenAI", monochrome = true),
    Claude(R.drawable.brand_claude, "Claude"),
    Anthropic(R.drawable.brand_anthropic, "Anthropic", monochrome = true),
    Qwen(R.drawable.brand_qwen, "Qwen"),
    Gemma(R.drawable.brand_gemma, "Google"),
    Meta(R.drawable.brand_meta, "Meta"),
    Microsoft(R.drawable.brand_microsoft, "Microsoft"),
    HuggingFace(R.drawable.brand_huggingface, "HuggingFace"),
    Mistral(R.drawable.brand_mistral, "Mistral"),
    Zhipu(null, "Zhipu GLM", monogram = "Z", monogramBgHex = 0xFF2563EBL),
    Moonshot(null, "Kimi", monochrome = true, monogram = "K", monogramBgHex = 0xFF111827L),
    Xai(null, "xAI", monochrome = true, monogram = "X", monogramBgHex = 0xFF0F172AL),
    MiniMax(null, "MiniMax", monogram = "M", monogramBgHex = 0xFFE11D48L),
}

internal object BrandResolver {
    private fun alias(value: String): Brand? {
        val v = value.trim().lowercase(Locale.ROOT)
        return when {
            v.contains("claude") || v.contains("haiku") || v.contains("sonnet") || v.contains("opus") -> Brand.Claude
            v.contains("anthropic") -> Brand.Anthropic
            v.contains("deepseek") || v.contains("deep seek") || v.contains("v4.1") || v.contains("v3.1") || v.contains("r1") -> Brand.DeepSeek
            v.contains("openai") || v.contains("open ai") || v.contains("codex") || v.contains("chatgpt") -> Brand.OpenAI
            v.contains("qwen") || v.contains("qwq") || v.contains("tongyi") -> Brand.Qwen
            v.contains("gemma") || v.contains("gemini") || v.contains("google") -> Brand.Gemma
            v.contains("llama") || v.contains("meta") -> Brand.Meta
            v.contains("phi-") || v.startsWith("phi") || v.contains("microsoft") -> Brand.Microsoft
            v.contains("mistral") || v.contains("mixtral") || v.contains("codestral") || v.contains("devstral") -> Brand.Mistral
            v.contains("smollm") || v.contains("huggingface") -> Brand.HuggingFace
            v.contains("glm") || v.contains("zhipu") || v.contains("bigmodel") -> Brand.Zhipu
            v.contains("kimi") || v.contains("moonshot") -> Brand.Moonshot
            v.contains("grok") || v == "xai" -> Brand.Xai
            v.contains("minimax") || v.contains("abab") -> Brand.MiniMax
            else -> null
        }
    }

    /**
     * Resolves a vendor brand from a model ID/name first (so e.g. `deepseek-v4.1-flash-1017`
     * via a proxy/relay still shows the DeepSeek whale icon), then falls back to provider/endpoint.
     */
    fun forModel(
        modelId: String?,
        modelName: String? = null,
        providerId: String = "",
        providerName: String = "",
        endpoint: String = "",
    ): Brand? {
        val candidates = listOfNotNull(modelId, modelName)
        for (raw in candidates) {
            val v = raw.trim().lowercase(Locale.ROOT)
            if (v.isBlank()) continue
            when {
                v.contains("claude") || v.contains("haiku") || v.contains("sonnet") || v.contains("opus") -> return Brand.Claude
                v.contains("anthropic") -> return Brand.Anthropic
                v.contains("deepseek") || v.contains("v4.1") || v.contains("v3.1") || v.contains("r1") -> return Brand.DeepSeek
                v.startsWith("gpt") || v.contains("/gpt") ||
                    v.startsWith("o1") || v.startsWith("o3") || v.startsWith("o4") ||
                    v.contains("codex") || v.contains("chatgpt") -> return Brand.OpenAI
                v.contains("qwen") || v.contains("qwq") -> return Brand.Qwen
                v.contains("gemma") || v.contains("gemini") -> return Brand.Gemma
                v.contains("llama") -> return Brand.Meta
                v.startsWith("phi") || v.contains("/phi") -> return Brand.Microsoft
                v.contains("mistral") || v.contains("mixtral") || v.contains("codestral") || v.contains("devstral") -> return Brand.Mistral
                v.contains("smollm") -> return Brand.HuggingFace
                v.contains("glm") || v.contains("chatglm") || v.contains("zhipu") -> return Brand.Zhipu
                v.contains("kimi") || v.contains("moonshot") -> return Brand.Moonshot
                v.contains("grok") -> return Brand.Xai
                v.contains("minimax") || v.contains("abab") -> return Brand.MiniMax
            }
        }
        return provider(providerId, providerName, endpoint)
            ?: alias(providerName)
            ?: alias(providerId)
    }

    // An explicit endpoint is authoritative when resolving a provider row directly.
    fun provider(id: String, name: String, endpoint: String): Brand? {
        if (endpoint.isBlank()) return alias(id) ?: alias(name)
        val uri = runCatching { URI(endpoint.trim()) }.getOrNull() ?: return alias(id) ?: alias(name)
        if (uri.scheme?.lowercase(Locale.ROOT) !in listOf("https", "http") || uri.userInfo != null) return null
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        return when {
            host == "api.deepseek.com" || host == "api.deepseek.cn" || host.endsWith(".deepseek.com") -> Brand.DeepSeek
            host == "api.openai.com" || host.endsWith(".openai.com") -> Brand.OpenAI
            host == "api.anthropic.com" || host.endsWith(".anthropic.com") -> Brand.Anthropic
            host.contains("dashscope") || host.contains("aliyuncs") -> Brand.Qwen
            host.contains("generativelanguage.googleapis.com") -> Brand.Gemma
            host.contains("mistral.ai") -> Brand.Mistral
            host.contains("huggingface.co") -> Brand.HuggingFace
            else -> alias(id) ?: alias(name)
        }
    }

    fun family(family: String): Brand? = alias(family)
}

/** Decorative beside the visible provider/family label; pass a description for standalone use.
 * Original color assets sit on a crisp light tile in both themes to preserve their contrast.
 * Provenance and license: assets/brand-logos-NOTICE.txt.
 */
@Composable
internal fun BrandLogo(
    brand: Brand?,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = null,
) {
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(size * 0.28f),
        color = when {
            brand == null -> DswTheme.colors.bgLayer1
            brand.drawable != null -> Color.White
            else -> Color(brand.monogramBgHex)
        },
        border = BorderStroke(0.5.dp, DswTheme.colors.borderL2),
    ) {
        Box(Modifier.padding(size * 0.16f), contentAlignment = Alignment.Center) {
            when {
                brand?.drawable != null -> Image(painterResource(brand.drawable), contentDescription)
                brand != null -> BareVectorBrandGlyph(brand = brand, size = size * 0.62f, forceOnDark = true)
                else -> Icon(Icons.Outlined.Dns, contentDescription, tint = DswTheme.colors.labelSecondary)
            }
        }
    }
}

/**
 * Pure, frameless vendor brand icon — ZERO circular avatar frame, ZERO white/colored backing plate.
 * Monochrome brand PNGs (Anthropic, OpenAI) automatically adapt to light/dark foreground color;
 * colorful brand PNGs (DeepSeek whale, Qwen, Gemma, Meta, Mistral, etc.) render natively;
 * vector brands (Zhipu GLM, Kimi, xAI, MiniMax) draw clean bare vector marks directly.
 */
@Composable
internal fun ModelBrandBadge(
    brand: Brand?,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    val isLight = DswTheme.colors.isLight
    val monoTint = DswTheme.colors.labelPrimary

    if (brand != null) {
        Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
            if (brand.drawable != null) {
                Image(
                    painter = painterResource(brand.drawable),
                    contentDescription = brand.displayName,
                    contentScale = ContentScale.Fit,
                    colorFilter = if (brand.monochrome) ColorFilter.tint(monoTint) else null,
                    modifier = Modifier.size(size),
                )
            } else {
                BareVectorBrandGlyph(
                    brand = brand,
                    size = size,
                    forceOnDark = !isLight,
                )
            }
        }
    } else {
        Icon(
            Icons.Outlined.AutoAwesome,
            contentDescription = null,
            modifier = modifier.size(size * 0.88f),
            tint = DswTheme.colors.accent,
        )
    }
}

/**
 * Bare geometric vector brand emblems for vendors without bundled PNG assets (GLM, Kimi, xAI, MiniMax).
 * Rendered with zero background plate or circle border.
 */
@Composable
private fun BareVectorBrandGlyph(
    brand: Brand,
    size: Dp,
    forceOnDark: Boolean,
) {
    val monoColor = if (forceOnDark) Color(0xFFF3F4F6) else Color(0xFF14171F)
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = (w * 0.145f).coerceAtLeast(1.8f)

        when (brand) {
            Brand.Zhipu -> {
                // Sleek Zhipu GLM geometric Z mark (pure blue icon, zero backing circle)
                val color = if (forceOnDark) Color(0xFF5B9BFF) else Color(0xFF2563EB)
                val path = Path().apply {
                    moveTo(w * 0.18f, h * 0.22f)
                    lineTo(w * 0.82f, h * 0.22f)
                    lineTo(w * 0.20f, h * 0.78f)
                    lineTo(w * 0.82f, h * 0.78f)
                }
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                // Signature corner accent dot
                drawCircle(
                    color = if (forceOnDark) Color(0xFF93C5FD) else Color(0xFF3B82F6),
                    radius = sw * 0.45f,
                    center = Offset(w * 0.20f, h * 0.50f),
                )
            }
            Brand.Moonshot -> {
                // Crisp geometric Kimi K glyph
                drawLine(monoColor, Offset(w * 0.24f, h * 0.18f), Offset(w * 0.24f, h * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(monoColor, Offset(w * 0.76f, h * 0.18f), Offset(w * 0.28f, h * 0.52f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(monoColor, Offset(w * 0.36f, h * 0.47f), Offset(w * 0.78f, h * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            Brand.Xai -> {
                // Signature xAI asymmetrical slash X mark
                drawLine(monoColor, Offset(w * 0.20f, h * 0.22f), Offset(w * 0.78f, h * 0.80f), strokeWidth = sw * 1.15f, cap = StrokeCap.Round)
                drawLine(monoColor, Offset(w * 0.80f, h * 0.20f), Offset(w * 0.22f, h * 0.80f), strokeWidth = sw * 0.85f, cap = StrokeCap.Round)
            }
            Brand.MiniMax -> {
                // Sleek MiniMax wave-M glyph in rose-coral
                val color = if (forceOnDark) Color(0xFFFB7185) else Color(0xFFE11D48)
                val path = Path().apply {
                    moveTo(w * 0.14f, h * 0.78f)
                    lineTo(w * 0.24f, h * 0.24f)
                    lineTo(w * 0.50f, h * 0.62f)
                    lineTo(w * 0.76f, h * 0.24f)
                    lineTo(w * 0.86f, h * 0.78f)
                }
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            else -> {
                drawCircle(monoColor, radius = w * 0.28f, center = Offset(w * 0.5f, h * 0.5f))
            }
        }
    }
}
