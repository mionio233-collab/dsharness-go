package io.github.hakunm.deepseekharness.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.ModelSelection
import io.github.hakunm.deepseekharness.data.ModelView
import io.github.hakunm.deepseekharness.data.SessionModels
import io.github.hakunm.deepseekharness.data.modelLabel
import io.github.hakunm.deepseekharness.local.modelLabel
import io.github.hakunm.deepseekharness.local.reasoningEfforts
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.Brand
import io.github.hakunm.deepseekharness.ui.BrandResolver
import io.github.hakunm.deepseekharness.ui.LocalModeController
import io.github.hakunm.deepseekharness.ui.ModelBrandBadge
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur
import io.github.hakunm.deepseekharness.ui.theme.DswGlassSheetHandle
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import com.kyant.capsule.ContinuousRoundedRectangle
import io.github.neoruaa.glasmio.glass.GlasmioBackdropProvider
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.rememberCrossWindowBackdrop
import io.github.neoruaa.glasmio.ui.GlasmioSheetSurface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Formats a raw model id into a crisp short display name:
 * `deepseek-v4.1-flash-1017` -> `V4.1 Flash`, `claude-haiku-5-5` -> `Claude Haiku 5.5`,
 * `glm-5.4` -> `GLM 5.4`.
 */
internal fun shortModelDisplayName(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return "选择模型"
    val slash = trimmed.indexOf('/')
    val withoutPrefix = if (slash > 0) trimmed.substring(slash + 1) else trimmed
    val noDeepSeek = withoutPrefix
        .replace(Regex("^deepseek[-_ ]?", RegexOption.IGNORE_CASE), "")
        .replace(Regex("-\\d{4,8}$"), "")
    val tokens = noDeepSeek.split(Regex("[-_ ]+")).filter { it.isNotBlank() }
    if (tokens.isEmpty()) return trimmed
    val merged = mutableListOf<String>()
    var i = 0
    while (i < tokens.size) {
        val cur = tokens[i]
        val nxt = tokens.getOrNull(i + 1)
        if (cur.all { it.isDigit() } && nxt != null && nxt.all { it.isDigit() } && cur.length <= 2 && nxt.length <= 2) {
            merged += "$cur.$nxt"
            i += 2
        } else {
            merged += cur
            i += 1
        }
    }
    return merged.joinToString(" ") { w ->
        when {
            w.length == 1 -> w.uppercase(Locale.ROOT)
            w.startsWith("v", ignoreCase = true) && w.drop(1).firstOrNull()?.isDigit() == true ->
                "V" + w.drop(1)
            w.equals("gpt", ignoreCase = true) -> "GPT"
            w.equals("glm", ignoreCase = true) -> "GLM"
            w.equals("r1", ignoreCase = true) -> "R1"
            else -> w[0].uppercaseChar() + w.substring(1)
        }
    }
}

internal fun formatContextCompact(tokens: Long): String = when {
    tokens >= 1_000_000L -> {
        val m = tokens / 1_000_000.0
        if (tokens % 1_000_000L == 0L) "${tokens / 1_000_000L}M" else String.format(Locale.ROOT, "%.1fM", m)
    }
    tokens >= 1_000L -> "${tokens / 1_000L}K"
    else -> tokens.toString()
}

internal fun formatContextCompact(tokens: Int): String = formatContextCompact(tokens.toLong())

internal data class ReasoningStop(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
)

internal fun reasoningStopFor(id: String, fallbackName: String? = null): ReasoningStop {
    return when (id.trim().lowercase(Locale.ROOT)) {
        "off", "none", "disabled" -> ReasoningStop(id, "关闭", "关", "关闭深度思考 · 极速直答")
        "minimal" -> ReasoningStop(id, "极轻", "轻", "极轻推理 · 快速响应")
        "low" -> ReasoningStop(id, "低", "低", "轻度推理 · 速度优先")
        "medium", "med", "default" -> ReasoningStop(id, "中", "中", "均衡推理 · 兼顾质量与速度")
        "high" -> ReasoningStop(id, "高", "高", "深度推理 · 复杂分析与多步工具")
        "xhigh" -> ReasoningStop(id, "Ultra", "Ultra", "超深推理 · 难题重构与架构攻坚")
        "max" -> ReasoningStop(id, "Ultra", "Ultra", "极限推理 · 充分展开思维链")
        else -> ReasoningStop(id, fallbackName ?: id, fallbackName ?: id, "自定义推理强度：$id")
    }
}

private data class StarParticle(
    val xFrac: Float,
    val yFrac: Float,
    val radiusDp: Float,
    val phase: Float,
    val speedWeight: Float,
)

private val CodexStarField = listOf(
    StarParticle(0.04f, 0.66f, 1.25f, 0.2f, 0.85f),
    StarParticle(0.09f, 0.30f, 1.00f, 1.1f, 1.25f),
    StarParticle(0.14f, 0.56f, 1.45f, 2.4f, 1.05f),
    StarParticle(0.19f, 0.22f, 1.10f, 3.6f, 1.38f),
    StarParticle(0.24f, 0.78f, 1.75f, 0.8f, 0.78f),
    StarParticle(0.29f, 0.44f, 1.15f, 4.2f, 1.18f),
    StarParticle(0.34f, 0.68f, 1.55f, 1.9f, 0.96f),
    StarParticle(0.39f, 0.26f, 0.95f, 5.1f, 1.42f),
    StarParticle(0.44f, 0.74f, 1.30f, 2.7f, 1.10f),
    StarParticle(0.49f, 0.46f, 1.65f, 0.4f, 0.88f),
    StarParticle(0.54f, 0.20f, 1.05f, 3.1f, 1.30f),
    StarParticle(0.59f, 0.62f, 1.45f, 4.8f, 1.02f),
    StarParticle(0.64f, 0.34f, 1.20f, 1.5f, 1.22f),
    StarParticle(0.69f, 0.78f, 1.80f, 2.9f, 0.82f),
    StarParticle(0.74f, 0.48f, 1.25f, 0.6f, 1.15f),
    StarParticle(0.79f, 0.26f, 1.55f, 3.9f, 1.35f),
    StarParticle(0.84f, 0.64f, 1.10f, 5.4f, 0.94f),
    StarParticle(0.89f, 0.40f, 1.35f, 2.1f, 1.28f),
    StarParticle(0.94f, 0.72f, 1.15f, 4.4f, 1.06f),
    StarParticle(0.12f, 0.82f, 0.95f, 1.7f, 1.45f),
    StarParticle(0.47f, 0.18f, 1.20f, 3.3f, 0.92f),
    StarParticle(0.77f, 0.80f, 1.05f, 0.9f, 1.40f),
)

/**
 * Custom drawn Lightning Bolt glyph supporting crisp hollow outline (fastMode OFF, Image 4)
 * and solid vibrant fill (fastMode ON, Image 5).
 */
@Composable
private fun LightningBoltGlyph(
    filled: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(23.dp)) {
        val w = size.width
        val h = size.height
        val bolt = Path().apply {
            moveTo(w * 0.56f, h * 0.08f)
            lineTo(w * 0.20f, h * 0.55f)
            lineTo(w * 0.48f, h * 0.55f)
            lineTo(w * 0.42f, h * 0.92f)
            lineTo(w * 0.80f, h * 0.44f)
            lineTo(w * 0.52f, h * 0.44f)
            close()
        }
        if (filled) {
            drawPath(path = bolt, color = color, style = Fill)
        } else {
            drawPath(
                path = bolt,
                color = color,
                style = Stroke(
                    width = 1.65.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

/**
 * Authentic Codex / Astra Reasoning Strength Slider (strictly matching Images 4 & 5):
 *
 * 1. **Left Lightning `⚡` Toggle Button** (Speed / Fast Boost):
 *    - OFF (Image 4): hollow outlined gray bolt, no plate.
 *    - ON (Image 5): elevated rounded-square pill + solid glowing bolt tinted to the active tier.
 * 2. **Below Max Tier (Image 4)**:
 *    - Pure clean electric blue track (`#0084FF`) + subtle detent dots inside BOTH filled & unfilled tracks.
 *    - NO purple nebula gradient and NO starry particles when `⚡` is OFF!
 *    - When `⚡` is clicked ON below max tier, high-speed blue/white warp particles sprint across the blue track!
 * 3. **At MAX Tier ONLY (Image 5)**:
 *    - Unlocks the deep cobalt → cosmic violet/purple nebula gradient (`#1C5CFF` → `#7B5CFA` → `#B36BFF`),
 *      vivid purple tier label, and twinkling cosmic starlight particles.
 *    - When `⚡` is clicked ON at max tier, the starlight particles smoothly accelerate (~15× velocity)
 *      into a warp-speed horizontal sprint with luminous motion streaks!
 */
@Composable
internal fun CodexReasoningSlider(
    stops: List<ReasoningStop>,
    selectedId: String?,
    onSelect: (ReasoningStop) -> Unit,
    fastMode: Boolean = false,
    onToggleFastMode: () -> Unit = {},
    modelBrand: Brand? = null,
    modelName: String? = null,
    onReset: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (stops.isEmpty()) return
    val haptic = LocalHapticFeedback.current
    val isLight = DswTheme.colors.isLight
    val reduceMotion = DswTheme.glass.reduceMotion

    val currentIndex = remember(stops, selectedId) {
        stops.indexOfFirst { it.id.equals(selectedId, ignoreCase = true) }
            .takeIf { it >= 0 } ?: (stops.lastIndex / 2).coerceAtLeast(0)
    }
    val activeStop = stops[currentIndex]
    val maxIdx = (stops.size - 1).coerceAtLeast(1)

    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(currentIndex.toFloat() / maxIdx) }

    val targetFraction = if (dragging) dragFraction else currentIndex.toFloat() / maxIdx
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction.coerceIn(0f, 1f),
        animationSpec = spring(
            dampingRatio = 0.74f,
            stiffness = 460f,
        ),
        label = "codex-pill-fraction",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging) 1.07f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 500f),
        label = "codex-pill-thumb-scale",
    )

    // ONLY the highest stop activates the blue->purple cosmic nebula effect!
    val isAtMaxTier = stops.size > 1 && (
        (!dragging && currentIndex == stops.lastIndex) ||
            (dragging && dragFraction >= 0.90f)
        )
    val cosmicMix by animateFloatAsState(
        targetValue = if (isAtMaxTier) 1f else 0f,
        animationSpec = tween(durationMillis = 320),
        label = "codex-cosmic-max-only",
    )

    // Smoothly ramps particle velocity & streak length when Lightning (fastMode) is toggled ON!
    val sprintBlend by animateFloatAsState(
        targetValue = if (fastMode) 1f else 0f,
        animationSpec = tween(durationMillis = 380),
        label = "codex-sprint-blend",
    )

    // Particles appear ONLY at max tier (cosmic stars) OR when Lightning fast-boost is active!
    val particlesVisibleTarget = if (isAtMaxTier || fastMode) 1f else 0f
    val particleAlpha by animateFloatAsState(
        targetValue = particlesVisibleTarget,
        animationSpec = tween(durationMillis = 260),
        label = "codex-particle-alpha",
    )

    // Continuous velocity-integrated frame clock so toggling ⚡ accelerates smoothly with ZERO phase jump!
    var travelOffset by remember { mutableFloatStateOf(0f) }
    var twinkleClock by remember { mutableFloatStateOf(0f) }
    val currentSprintBlend by rememberUpdatedState(sprintBlend)
    val shouldAnimateParticles = !reduceMotion && (isAtMaxTier || fastMode || particleAlpha > 0.02f)
    LaunchedEffect(shouldAnimateParticles) {
        if (!shouldAnimateParticles) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNanos != 0L) {
                    val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val s = currentSprintBlend
                    // Gentle cosmic drift (0.045/s) -> Hyper-sprint dash (0.82/s) when ⚡ is ON!
                    val velocity = 0.045f + s * 0.775f
                    travelOffset = (travelOffset + dt * velocity) % 1000f
                    twinkleClock = (twinkleClock + dt * (1.8f + s * 5.2f)) % 628.3f
                }
                lastNanos = now
            }
        }
    }

    // Tier label & active lightning tint:
    // Normal stops -> clean sky/electric blue (Image 4); Max stop ONLY -> vivid cosmic purple (Image 5)
    val targetTierColor = when {
        activeStop.id.equals("off", true) || activeStop.id.equals("none", true) ->
            if (isLight) Color(0xFF64748B) else Color(0xFF94A3B8)
        isAtMaxTier -> if (isLight) Color(0xFF8B3DFF) else Color(0xFFA855F7)
        else -> if (isLight) Color(0xFF0A84FF) else Color(0xFF66B2FF)
    }
    val tierColor by animateColorAsState(
        targetValue = targetTierColor,
        animationSpec = tween(220),
        label = "codex-tier-color",
    )

    val boltScale by animateFloatAsState(
        targetValue = if (fastMode) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 500f),
        label = "codex-bolt-scale",
    )
    val boltColor by animateColorAsState(
        targetValue = if (fastMode) {
            if (isAtMaxTier) Color(0xFFA45BFF) else Color(0xFF1E9BFF)
        } else {
            if (isLight) Color(0xFF64748B) else Color(0xFF9096A2)
        },
        animationSpec = tween(200),
        label = "codex-bolt-color",
    )

    fun commitFraction(frac: Float) {
        val idx = (frac.coerceIn(0f, 1f) * maxIdx).roundToInt().coerceIn(0, stops.lastIndex)
        if (idx != currentIndex) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSelect(stops[idx])
        }
    }

    DswGlassSurface(
        modifier = modifier.fillMaxWidth(),
        tier = GlassTier.CARD,
        cornerRadius = 22.dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Top 2-row Codex/Astra Header:
            // Row 1: [⚡ toggle] ─────── [Tier] ─────── [↺ reset]  (strictly horizontally aligned!)
            // Row 2:      [BrandIcon] model-name ›                 (centered full-width underneath)
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Pure frameless clickable Speed-Boost Lightning Toggle (icon color/fill changes only, ZERO plate!)
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleFastMode()
                            }
                            .semantics {
                                contentDescription = "极速响应模式"
                                stateDescription = if (fastMode) "已开启" else "已关闭"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        LightningBoltGlyph(
                            filled = fastMode,
                            color = boltColor,
                            modifier = Modifier.graphicsLayer {
                                scaleX = boltScale
                                scaleY = boltScale
                            },
                        )
                    }

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = activeStop.label,
                            color = tierColor,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (onReset != null) onReset()
                                else {
                                    val defaultIdx = (stops.size / 2).coerceIn(0, stops.lastIndex)
                                    onSelect(stops[defaultIdx])
                                }
                            }
                            .semantics { contentDescription = "重置推理等级" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = if (isLight) Color(0xFF64748B) else Color(0xFF9CA3AF),
                        )
                    }
                }

                if (!modelName.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                    ) {
                        if (modelBrand != null) {
                            ModelBrandBadge(brand = modelBrand, size = 20.dp)
                        }
                        Text(
                            text = modelName,
                            color = if (isLight) Color(0xFF334155) else Color(0xFFD1D5DB),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = if (isLight) Color(0xFF64748B) else Color(0xFF9CA3AF),
                        )
                    }
                }
            }

            // Thick 34dp Pill Capsule Track (strictly faithful to Images 4 & 5!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(stops) {
                        detectTapGestures { offset ->
                            val r = 17.dp.toPx()
                            val usable = (trackWidthPx - r * 2f).coerceAtLeast(1f)
                            val f = ((offset.x - r) / usable).coerceIn(0f, 1f)
                            commitFraction(f)
                        }
                    }
                    .pointerInput(stops) {
                        detectHorizontalDragGestures(
                            onDragStart = { startOffset ->
                                dragging = true
                                val r = 17.dp.toPx()
                                val usable = (trackWidthPx - r * 2f).coerceAtLeast(1f)
                                dragFraction = ((startOffset.x - r) / usable).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                commitFraction(dragFraction)
                                dragging = false
                            },
                            onDragCancel = { dragging = false },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val r = 17.dp.toPx()
                                val usable = (trackWidthPx - r * 2f).coerceAtLeast(1f)
                                val next = ((change.position.x - r) / usable).coerceIn(0f, 1f)
                                dragFraction = next
                                commitFraction(next)
                            },
                        )
                    },
            ) {
                Canvas(Modifier.matchParentSize()) {
                    val trackH = 34.dp.toPx()
                    val trackRadius = trackH * 0.5f
                    val trackTop = (size.height - trackH) * 0.5f
                    val cy = size.height * 0.5f
                    val usable = (size.width - trackH).coerceAtLeast(1f)
                    val thumbCenterX = trackRadius + usable * animatedFraction

                    // 1. Recessed unfilled pill rail
                    drawRoundRect(
                        color = if (isLight) Color(0xFFE0E5EE) else Color(0xFF393B40),
                        topLeft = Offset(0f, trackTop),
                        size = Size(size.width, trackH),
                        cornerRadius = CornerRadius(trackRadius, trackRadius),
                    )

                    // 2. Filled track capsule:
                    //    - Below max tier: PURE electric blue (#0084FF) — Image 4
                    //    - At MAX tier ONLY: Cobalt blue -> Indigo -> Cosmic purple nebula — Image 5
                    val filledRight = (thumbCenterX + trackRadius).coerceIn(trackH, size.width)
                    val filledPath = Path().apply {
                        addRoundRect(
                            RoundRect(
                                left = 0f,
                                top = trackTop,
                                right = filledRight,
                                bottom = trackTop + trackH,
                                cornerRadius = CornerRadius(trackRadius, trackRadius),
                            ),
                        )
                    }

                    val gradStart = lerp(Color(0xFF0084FF), Color(0xFF1E5CFF), cosmicMix)
                    val gradMid = lerp(Color(0xFF0088FF), Color(0xFF7B5CFA), cosmicMix)
                    val gradEnd = lerp(Color(0xFF0A93FF), Color(0xFFB36EFF), cosmicMix)

                    if (animatedFraction > 0.01f) {
                        clipPath(filledPath) {
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(gradStart, gradMid, gradEnd),
                                    startX = 0f,
                                    endX = filledRight,
                                ),
                                topLeft = Offset(0f, trackTop),
                                size = Size(filledRight, trackH),
                            )

                            // Subtle top inner glass gloss on the active bar
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.White.copy(alpha = 0.16f + 0.08f * cosmicMix), Color.Transparent),
                                    startY = trackTop,
                                    endY = trackTop + trackH * 0.42f,
                                ),
                                topLeft = Offset(0f, trackTop),
                                size = Size(filledRight, trackH * 0.42f),
                            )

                            // Starlight particles: ONLY visible at MAX tier OR when Lightning ⚡ fast-boost is ON!
                            if (particleAlpha > 0.01f) {
                                val particleSpan = (thumbCenterX - trackRadius * 0.45f).coerceAtLeast(1f)
                                CodexStarField.forEach { star ->
                                    val traveledFrac = (star.xFrac + travelOffset * star.speedWeight) % 1f
                                    val sx = traveledFrac * particleSpan
                                    val sy = trackTop + trackH * star.yFrac
                                    // Soft fade near left cap and right thumb edge
                                    val edgeFade = (
                                        (sx / (trackRadius * 0.7f)).coerceIn(0f, 1f) *
                                            ((particleSpan - sx) / (trackRadius * 0.7f)).coerceIn(0f, 1f)
                                        )
                                    val twinkle = 0.58f + 0.42f * sin(twinkleClock + star.phase).toFloat()
                                    val alpha = (particleAlpha * edgeFade * twinkle).coerceIn(0f, 1f)
                                    val rPx = star.radiusDp.dp.toPx()

                                    // Hyper-speed sprint motion tail when Lightning ⚡ is active!
                                    if (sprintBlend > 0.04f) {
                                        val tailLen = (14.dp.toPx() * sprintBlend * star.speedWeight)
                                            .coerceAtMost(sx)
                                        if (tailLen > 1.5f) {
                                            drawLine(
                                                brush = Brush.horizontalGradient(
                                                    colors = listOf(
                                                        Color.Transparent,
                                                        Color.White.copy(alpha = 0.78f * alpha),
                                                    ),
                                                    startX = sx - tailLen,
                                                    endX = sx,
                                                ),
                                                start = Offset(sx - tailLen, sy),
                                                end = Offset(sx, sy),
                                                strokeWidth = (rPx * 1.45f).coerceAtLeast(1.4f),
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                    }

                                    // Soft luminous star halo
                                    drawCircle(
                                        color = Color.White.copy(alpha = (0.30f + 0.16f * sprintBlend) * alpha),
                                        radius = rPx * (2.0f + 0.4f * sprintBlend),
                                        center = Offset(sx, sy),
                                    )
                                    // Crisp bright white star core
                                    drawCircle(
                                        color = Color.White.copy(alpha = 0.95f * alpha),
                                        radius = rPx,
                                        center = Offset(sx, sy),
                                    )
                                }
                            }
                        }
                    }

                    // 3. Centered Detent Dots along BOTH filled blue side (Image 4) and unfilled right rail!
                    for (i in stops.indices) {
                        val frac = if (stops.size == 1) 0.5f else i.toFloat() / maxIdx
                        val dotX = trackRadius + usable * frac
                        if (abs(dotX - thumbCenterX) > trackRadius * 0.78f) {
                            val inFilledZone = dotX < thumbCenterX
                            if (inFilledZone) {
                                // Image 4: crisp pale-blue dots inside the clean blue track (fade away when stars active)
                                val dotAlpha = (1f - particleAlpha) * 0.45f
                                if (dotAlpha > 0.02f) {
                                    drawCircle(
                                        color = Color.White.copy(alpha = dotAlpha),
                                        radius = 2.6.dp.toPx(),
                                        center = Offset(dotX, cy),
                                    )
                                }
                            } else {
                                drawCircle(
                                    color = if (isLight) {
                                        Color(0xFF64748B).copy(alpha = 0.36f)
                                    } else {
                                        Color.White.copy(alpha = 0.28f)
                                    },
                                    radius = 2.6.dp.toPx(),
                                    center = Offset(dotX, cy),
                                )
                            }
                        }
                    }

                    // 4. Pure Solid Luminous White Circular Thumb flush inside the capsule (Images 4 & 5!)
                    val thumbR = (trackRadius + 1.5.dp.toPx()) * thumbScale
                    drawCircle(
                        color = Color.Black.copy(alpha = if (isLight) 0.14f else 0.32f),
                        radius = thumbR + 2.dp.toPx(),
                        center = Offset(thumbCenterX, cy + 1.dp.toPx()),
                    )
                    drawCircle(
                        color = Color.White,
                        radius = thumbR,
                        center = Offset(thumbCenterX, cy),
                    )
                }
            }
        }
        }
    }
}

/**
 * Floating Apple iOS 26 Liquid Glass Sheet Container (matching Image 3: 4 rounded 28dp corners,
 * inset 10dp from screen edges, airy translucent frosted glass over the blurred backdrop,
 * crisp specular top rim & subtle bottom-right sky-blue glow).
 */
@Composable
internal fun AppleFloatingGlassSheetBody(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isLight = DswTheme.colors.isLight
    val isGlass = DswTheme.glass.isLiquidGlassActive
    val continuousShape = remember { ContinuousRoundedRectangle(28.dp) }
    val rawBlurBackdrop = LocalBlurBackdrop.current
    val crossWindowBackdrop = if (isGlass && rawBlurBackdrop != null) {
        rememberCrossWindowBackdrop(rawBlurBackdrop)
    } else null

    if (isGlass && crossWindowBackdrop != null) {
        GlasmioSheetSurface(
            modifier = modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            backdrop = crossWindowBackdrop,
            shape = continuousShape,
            interactive = true,
            glassFraction = 1f,
        ) {
            GlasmioBackdropProvider(crossWindowBackdrop) {
                Box(Modifier.fillMaxWidth()) {
                    if (!DswTheme.glass.reduceTransparency) {
                        Canvas(Modifier.matchParentSize().clip(continuousShape)) {
                            // Subtle bottom-right atmospheric horizon glow matching iOS 26/27 sheets
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        (if (isLight) Color(0xFF9AC9FF) else Color(0xFF2563EB)).copy(alpha = if (isLight) 0.16f else 0.14f),
                                        Color.Transparent,
                                    ),
                                    center = Offset(size.width * 0.92f, size.height * 0.92f),
                                    radius = size.width * 0.85f,
                                ),
                                radius = size.width * 0.85f,
                                center = Offset(size.width * 0.92f, size.height * 0.92f),
                            )
                        }
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        DswGlassSheetHandle()
                        content()
                    }
                }
            }
        }
    } else if (isGlass) {
        val shape = RoundedCornerShape(28.dp)
        io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
            modifier = modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            tier = GlassTier.SHEET,
            cornerRadius = 28.dp,
            tintOverride = if (isLight) Color(0xFFF6FAFF) else Color(0xFF131926),
            drawShadow = true,
        ) {
            if (!DswTheme.glass.reduceTransparency) {
                Canvas(Modifier.matchParentSize().clip(shape)) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                (if (isLight) Color(0xFF9AC9FF) else Color(0xFF2563EB)).copy(alpha = if (isLight) 0.22f else 0.18f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.92f, size.height * 0.92f),
                            radius = size.width * 0.85f,
                        ),
                        radius = size.width * 0.85f,
                        center = Offset(size.width * 0.92f, size.height * 0.92f),
                    )
                }
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                DswGlassSheetHandle()
                content()
            }
        }
    } else {
        val shape = RoundedCornerShape(28.dp)
        val bgBase = if (isLight) Color(0xFFFFFFFF) else Color(0xFF1A1C22)
        val border = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.12f)
        Box(
            modifier = modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .clip(shape)
                .background(bgBase)
                .border(1.dp, border, shape),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                DswGlassSheetHandle()
                content()
            }
        }
    }
}

/**
 * Local Mode Model & Codex Reasoning Sheet (Floating Apple Frosted Glass Sheet).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DshLocalModelPickerSheet(
    local: LocalModeController,
    onDismiss: () -> Unit,
    onOpenLocalConfig: (() -> Unit)? = null,
) {
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { local.refreshLocalModels() } }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isLight = DswTheme.colors.isLight

    val activeBrand = remember(local.localModel, local.provider, local.model) {
        local.localModel?.let { BrandResolver.forModel(it.id, it.name, providerName = it.template) }
            ?: BrandResolver.forModel(
                modelId = local.model,
                modelName = local.provider?.modelLabel(local.model.orEmpty())?.name,
                providerId = local.provider?.id.orEmpty(),
                providerName = local.provider?.name.orEmpty(),
                endpoint = local.provider?.baseUrl.orEmpty(),
            )
    }
    val activeModelTitle = local.localModel?.name
        ?: local.provider?.modelLabel(local.model.orEmpty())?.text?.takeIf { it.isNotBlank() }
        ?: "尚未选择模型"
    val contextLimit = local.modelContextLimit
    val apiOptions = local.selectableModels()
    val localModels = local.localModels()
    val providerGroups = remember(apiOptions) { apiOptions.groupBy { it.first.id } }
    // Interactive API provider filter ("all" | providerId | "local_offline")
    var selectedProviderFilter by remember(local.provider?.id, local.localModel?.id) {
        mutableStateOf(
            when {
                local.localModel != null && localModels.isNotEmpty() -> "local_offline"
                providerGroups.size == 1 -> providerGroups.keys.first()
                local.provider?.id != null && local.provider?.id in providerGroups.keys -> local.provider!!.id
                else -> "all"
            },
        )
    }
    val effortStops = remember(local.provider, local.model) {
        (local.provider?.reasoningEfforts(local.model) ?: listOf("Off", "Low", "Medium", "High", "Max"))
            .map { reasoningStopFor(it) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.36f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Clean Header: title + context badge only (model icon & name live prominently on the slider card!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            "选择模型",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DswTheme.colors.labelPrimary,
                        )
                        contextLimit?.let { lim ->
                            Surface(shape = CircleShape, color = DswTheme.colors.accentSoft) {
                                Text(
                                    "${formatContextCompact(lim.tokens)} 上下文",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    color = DswTheme.colors.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        if (local.localModel != null) {
                            Text(
                                activeModelTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = DswTheme.colors.labelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                    }
                }

                // Codex Reasoning Slider with clickable Lightning ⚡ Fast Mode & Max-Only Nebula (Images 4 & 5!)
                if (local.localModel == null) {
                    CodexReasoningSlider(
                        stops = effortStops,
                        selectedId = local.effort,
                        onSelect = { stop -> local.updateEffort(stop.id) },
                        fastMode = local.fastMode,
                        onToggleFastMode = { local.toggleFastMode() },
                        onReset = {
                            val defaultIdx = (effortStops.size / 2).coerceIn(0, effortStops.lastIndex)
                            local.updateEffort(effortStops[defaultIdx].id)
                            local.updateFastMode(false)
                        },
                        modelBrand = activeBrand,
                        modelName = activeModelTitle,
                    )
                }

                // Interactive API Provider Switcher & Add/Manage Vendor Strip (Point 2!)
                if (providerGroups.isNotEmpty() || localModels.isNotEmpty() || onOpenLocalConfig != null) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (providerGroups.size + (if (localModels.isNotEmpty()) 1 else 0) > 1) {
                            item("prov-chip:all") {
                                ProviderSelectorChip(
                                    label = "全部厂商",
                                    brand = null,
                                    selected = selectedProviderFilter == "all",
                                    showFallbackSparkle = false,
                                    onClick = { selectedProviderFilter = "all" },
                                )
                            }
                        }
                        providerGroups.forEach { (pid, entries) ->
                            val prov = entries.first().first
                            val pBrand = BrandResolver.provider(prov.id, prov.name, prov.baseUrl)
                            item("prov-chip:$pid") {
                                ProviderSelectorChip(
                                    label = prov.name,
                                    brand = pBrand,
                                    selected = selectedProviderFilter == pid,
                                    showFallbackSparkle = true,
                                    onClick = { selectedProviderFilter = pid },
                                )
                            }
                        }
                        if (localModels.isNotEmpty()) {
                            item("prov-chip:local_offline") {
                                ProviderSelectorChip(
                                    label = "本机离线",
                                    brand = null,
                                    selected = selectedProviderFilter == "local_offline",
                                    showFallbackSparkle = false,
                                    leadingIcon = Icons.Outlined.Memory,
                                    onClick = { selectedProviderFilter = "local_offline" },
                                )
                            }
                        }
                        if (onOpenLocalConfig != null) {
                            item("prov-chip:manage") {
                                val manageShape = CircleShape
                                val manageBg = if (isLight) Color(0xFF0F172A).copy(alpha = 0.055f) else Color.White.copy(alpha = 0.08f)
                                val manageBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.12f)
                                Row(
                                    modifier = Modifier
                                        .clip(manageShape)
                                        .background(manageBg)
                                        .border(0.75.dp, manageBorder, manageShape)
                                        .clickable { onDismiss(); onOpenLocalConfig() }
                                        .padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Outlined.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = DswTheme.colors.accent,
                                    )
                                    Text(
                                        "其他 API 厂商",
                                        color = DswTheme.colors.labelPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                // Provider-filtered Model Cards with bare vendor icons
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 264.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (apiOptions.isEmpty() && localModels.isEmpty()) {
                        item {
                            DswGlassSurface(Modifier.fillMaxWidth(), tier = GlassTier.CARD, drawShadow = false) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.local_models_none),
                                        color = DswTheme.colors.labelSecondary,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    if (onOpenLocalConfig != null) {
                                        DswGlassButton(
                                            onClick = { onDismiss(); onOpenLocalConfig() },
                                            variant = GlassVariant.TINTED,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text("配置 API Key 与模型服务商", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val visibleProviderGroups = if (selectedProviderFilter == "all") {
                        providerGroups
                    } else {
                        providerGroups.filterKeys { it == selectedProviderFilter }
                    }
                    visibleProviderGroups.forEach { (_, groupEntries) ->
                        val provider = groupEntries.first().first
                        val providerBrand = BrandResolver.provider(provider.id, provider.name, provider.baseUrl)
                        item("prov:${provider.id}") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (selectedProviderFilter == "all" && providerGroups.size > 1) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        ModelBrandBadge(brand = providerBrand, size = 16.dp)
                                        Text(
                                            provider.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = DswTheme.colors.labelSecondary,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                                groupEntries.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { (prov, modelId) ->
                                            val label = prov.modelLabel(modelId)
                                            val isCurrent = local.localModel == null &&
                                                local.provider?.id == prov.id && local.model == modelId
                                            val brand = BrandResolver.forModel(
                                                modelId = modelId,
                                                modelName = label.name,
                                                providerId = prov.id,
                                                providerName = prov.name,
                                                endpoint = prov.baseUrl,
                                            )
                                            val releaseTag = label.release
                                                ?: Regex("-(\\d{4,8})$").find(modelId)?.groupValues?.getOrNull(1)
                                            ModelSelectCard(
                                                brand = brand,
                                                title = shortModelDisplayName(label.name),
                                                subtitle = modelId,
                                                release = releaseTag,
                                                selected = isCurrent,
                                                onClick = { local.select(prov, modelId) },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    if (localModels.isNotEmpty() && (selectedProviderFilter == "all" || selectedProviderFilter == "local_offline")) {
                        item("local-offline-group") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Outlined.Memory, null, Modifier.size(16.dp), tint = DswTheme.colors.accent)
                                    Text("本机离线模型", style = MaterialTheme.typography.labelLarge, color = DswTheme.colors.labelSecondary)
                                }
                                localModels.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { lm ->
                                            val isCurrent = local.localModel?.id == lm.id
                                            val brand = BrandResolver.forModel(lm.id, lm.name, providerName = lm.template)
                                            val sizeMb = (lm.sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
                                            ModelSelectCard(
                                                brand = brand,
                                                title = lm.name,
                                                subtitle = "$sizeMb MB · 本地",
                                                release = "${formatContextCompact(lm.contextSize)} ctx",
                                                selected = isCurrent,
                                                onClick = { local.selectLocalModel(lm) },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Remote DSH Model & Codex Reasoning Sheet (Floating Apple Frosted Glass Sheet).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DshRemoteModelPickerSheet(
    catalog: SessionModels?,
    currentSelection: ModelSelection?,
    onSelect: (ModelSelection) -> Unit,
    onDismiss: () -> Unit,
    state: HarnessState? = null,
    viewModel: HarnessViewModel? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val localController = remember { LocalModeController.get(context) }
    val isLight = DswTheme.colors.isLight

    val current = currentSelection ?: catalog?.current
    val activeModel: Pair<String, ModelView>? = remember(catalog, current) {
        if (catalog == null || current == null) return@remember null
        catalog.groups.firstNotNullOfOrNull { g ->
            g.models.firstOrNull { g.id == current.provider && it.id == current.model }?.let { g.id to it }
        }
    }
    val activeBrand = activeModel?.let { (gid, mv) ->
        BrandResolver.forModel(mv.id, mv.name, providerId = gid)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.36f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val hasRemoteSlider = catalog != null &&
                    activeModel?.second?.reasoning?.efforts.orEmpty().isNotEmpty() &&
                    current != null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            stringResource(R.string.session_configuration),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DswTheme.colors.labelPrimary,
                        )
                        if (!hasRemoteSlider && activeModel != null) {
                            ModelBrandBadge(brand = activeBrand, size = 18.dp)
                            Text(
                                activeModel.second.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = DswTheme.colors.labelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                    }
                }

                if (catalog == null) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                } else {
                    val efforts = activeModel?.second?.reasoning?.efforts.orEmpty()
                    if (efforts.isNotEmpty() && activeModel != null && current != null) {
                        val stops = remember(efforts) { efforts.map { reasoningStopFor(it.id, it.name) } }
                        CodexReasoningSlider(
                            stops = stops,
                            selectedId = current.reasoningEffort ?: activeModel.second.reasoning?.defaultEffort,
                            onSelect = { stop ->
                                onSelect(ModelSelection(activeModel.first, activeModel.second.id, stop.id))
                            },
                            fastMode = localController.fastMode,
                            onToggleFastMode = { localController.toggleFastMode() },
                            onReset = {
                                val def = activeModel.second.reasoning?.defaultEffort ?: stops[stops.size / 2].id
                                onSelect(ModelSelection(activeModel.first, activeModel.second.id, def))
                                localController.updateFastMode(false)
                            },
                            modelBrand = activeBrand,
                            modelName = activeModel.second.name,
                        )
                    }

                    if (catalog.groups.size > 1) {
                        var remoteGroupFilter by remember(current?.provider) {
                            mutableStateOf(current?.provider?.takeIf { pid -> catalog.groups.any { it.id == pid } } ?: "all")
                        }
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            item("rem-chip:all") {
                                ProviderSelectorChip(
                                    label = "全部厂商",
                                    brand = null,
                                    selected = remoteGroupFilter == "all",
                                    showFallbackSparkle = false,
                                    onClick = { remoteGroupFilter = "all" },
                                )
                            }
                            catalog.groups.forEach { group ->
                                val gBrand = BrandResolver.provider(group.id, group.name, "")
                                item("rem-chip:${group.id}") {
                                    ProviderSelectorChip(
                                        label = group.name,
                                        brand = gBrand,
                                        selected = remoteGroupFilter == group.id,
                                        showFallbackSparkle = true,
                                        onClick = { remoteGroupFilter = group.id },
                                    )
                                }
                            }
                        }

                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.48f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (state != null && viewModel != null && state.agentPresets.isNotEmpty()) {
                                val session = state.sessions.find { it.id == state.selectedSessionId }
                                val currentPreset = session?.agentPreset
                                    ?: state.agentPresets.firstOrNull { it.isDefault && it.available }?.id
                                item("remote-agent-presets") {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            stringResource(R.string.task_server_modes),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = DswTheme.colors.labelSecondary,
                                        )
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            state.agentPresets.take(3).forEach { preset ->
                                                val sel = preset.id == currentPreset
                                                val enabled = session?.blank == true && preset.available &&
                                                    "chat.write" in state.device?.scopes.orEmpty() && !state.busy
                                                Surface(
                                                    onClick = { if (enabled) viewModel.selectAgentPreset(preset.id) },
                                                    shape = RoundedCornerShape(14.dp),
                                                    color = if (sel) DswTheme.colors.accentSoft else DswTheme.colors.bgLayer1,
                                                    border = BorderStroke(
                                                        if (sel) 1.5.dp else 0.75.dp,
                                                        if (sel) DswTheme.colors.accent else DswTheme.colors.borderL1,
                                                    ),
                                                    modifier = Modifier.weight(1f),
                                                ) {
                                                    Text(
                                                        preset.name,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                                        color = if (sel) DswTheme.colors.accent else DswTheme.colors.labelPrimary,
                                                        fontSize = 12.sp,
                                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        textAlign = TextAlign.Center,
                                                    )
                                                }
                                            }
                                        }
                                        HorizontalDivider(color = DswTheme.colors.borderL1.copy(alpha = 0.6f))
                                    }
                                }
                            }

                            val visibleRemoteGroups = if (remoteGroupFilter == "all") catalog.groups
                            else catalog.groups.filter { it.id == remoteGroupFilter }
                            visibleRemoteGroups.forEach { group ->
                                val groupBrand = BrandResolver.provider(group.id, group.name, "")
                                item("remote-group:${group.id}") {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (remoteGroupFilter == "all") {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                ModelBrandBadge(brand = groupBrand, size = 16.dp)
                                                Text(
                                                    group.name,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = DswTheme.colors.labelSecondary,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                            }
                                        }
                                        group.models.chunked(2).forEach { pair ->
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                pair.forEach { model ->
                                                    val isSelected = if (group.id == "local") {
                                                        localController.localModel?.id == model.id
                                                    } else {
                                                        current?.provider == group.id && current.model == model.id
                                                    }
                                                    val brand = BrandResolver.forModel(
                                                        modelId = model.id,
                                                        modelName = model.name,
                                                        providerId = group.id,
                                                        providerName = group.name,
                                                    )
                                                    val lbl = modelLabel(group.id, model)
                                                    val releaseTag = lbl.release
                                                        ?: Regex("-(\\d{4,8})$").find(model.id)?.groupValues?.getOrNull(1)
                                                    ModelSelectCard(
                                                        brand = brand,
                                                        title = shortModelDisplayName(model.name),
                                                        subtitle = model.description ?: model.id,
                                                        release = releaseTag,
                                                        selected = isSelected,
                                                        onClick = {
                                                            if (group.id == "local") {
                                                                val lm = localController.localModels().firstOrNull { it.id == model.id }
                                                                localController.selectLocalModel(lm)
                                                                onDismiss()
                                                            } else {
                                                                localController.selectLocalModel(null)
                                                                onSelect(
                                                                    ModelSelection(
                                                                        group.id,
                                                                        model.id,
                                                                        model.reasoning?.defaultEffort ?: current?.reasoningEffort,
                                                                    ),
                                                                )
                                                            }
                                                        },
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().fillMaxHeight(0.50f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (state != null && viewModel != null && state.agentPresets.isNotEmpty()) {
                            val session = state.sessions.find { it.id == state.selectedSessionId }
                            val currentPreset = session?.agentPreset
                                ?: state.agentPresets.firstOrNull { it.isDefault && it.available }?.id
                            item("remote-agent-presets") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        stringResource(R.string.task_server_modes),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = DswTheme.colors.labelSecondary,
                                    )
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        state.agentPresets.take(3).forEach { preset ->
                                            val sel = preset.id == currentPreset
                                            val enabled = session?.blank == true && preset.available &&
                                                "chat.write" in state.device?.scopes.orEmpty() && !state.busy
                                            Surface(
                                                onClick = { if (enabled) viewModel.selectAgentPreset(preset.id) },
                                                shape = RoundedCornerShape(14.dp),
                                                color = if (sel) DswTheme.colors.accentSoft else DswTheme.colors.bgLayer1,
                                                border = BorderStroke(
                                                    if (sel) 1.5.dp else 0.75.dp,
                                                    if (sel) DswTheme.colors.accent else DswTheme.colors.borderL1,
                                                ),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text(
                                                    preset.name,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                                    color = if (sel) DswTheme.colors.accent else DswTheme.colors.labelPrimary,
                                                    fontSize = 12.sp,
                                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = DswTheme.colors.borderL1.copy(alpha = 0.6f))
                                }
                            }
                        }

                        catalog.groups.forEach { group ->
                            val groupBrand = BrandResolver.provider(group.id, group.name, "")
                            item("remote-group:${group.id}") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        ModelBrandBadge(brand = groupBrand, size = 16.dp)
                                        Text(
                                            group.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = DswTheme.colors.labelSecondary,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    group.models.chunked(2).forEach { pair ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            pair.forEach { model ->
                                                val isSelected = if (group.id == "local") {
                                                    localController.localModel?.id == model.id
                                                } else {
                                                    current?.provider == group.id && current.model == model.id
                                                }
                                                val brand = BrandResolver.forModel(
                                                    modelId = model.id,
                                                    modelName = model.name,
                                                    providerId = group.id,
                                                    providerName = group.name,
                                                )
                                                val lbl = modelLabel(group.id, model)
                                                val releaseTag = lbl.release
                                                    ?: Regex("-(\\d{4,8})$").find(model.id)?.groupValues?.getOrNull(1)
                                                ModelSelectCard(
                                                    brand = brand,
                                                    title = shortModelDisplayName(model.name),
                                                    subtitle = model.description ?: model.id,
                                                    release = releaseTag,
                                                    selected = isSelected,
                                                    onClick = {
                                                        if (group.id == "local") {
                                                            val lm = localController.localModels().firstOrNull { it.id == model.id }
                                                            localController.selectLocalModel(lm)
                                                            onDismiss()
                                                        } else {
                                                            localController.selectLocalModel(null)
                                                            onSelect(
                                                                ModelSelection(
                                                                    group.id,
                                                                    model.id,
                                                                    model.reasoning?.defaultEffort ?: current?.reasoningEffort,
                                                                ),
                                                            )
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderSelectorChip(
    label: String,
    brand: Brand?,
    selected: Boolean,
    showFallbackSparkle: Boolean,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val bg = when {
        selected && isLight -> Color(0xFFE5F0FF)
        selected && !isLight -> Color(0xFF1D2E4B)
        isLight -> Color.White.copy(alpha = 0.72f)
        else -> Color.White.copy(alpha = 0.06f)
    }
    val border = if (selected) accent
    else if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f)

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(if (selected) 1.25.dp else 0.75.dp, border, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        when {
            leadingIcon != null -> Icon(leadingIcon, null, Modifier.size(15.dp), tint = if (selected) accent else DswTheme.colors.labelSecondary)
            brand != null || showFallbackSparkle -> ModelBrandBadge(brand = brand, size = 15.dp)
        }
        Text(
            text = label,
            color = if (selected) accent else DswTheme.colors.labelPrimary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun ModelSelectCard(
    brand: Brand?,
    title: String,
    subtitle: String,
    release: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val shape = RoundedCornerShape(16.dp)
    val bg = when {
        selected && isLight -> Color(0xFFE7F0FF)
        selected && !isLight -> Color(0xFF1D2D49)
        isLight -> Color(0xFFFFFFFF).copy(alpha = 0.72f)
        else -> Color(0xFF1D212B).copy(alpha = 0.72f)
    }
    val borderColor = if (selected) accent else (if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.09f))

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(if (selected) 1.5.dp else 0.75.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                ModelBrandBadge(brand = brand, size = 19.dp)
                Text(
                    title,
                    color = DswTheme.colors.labelPrimary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Box(
                        modifier = Modifier.size(18.dp).clip(CircleShape).background(accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Check, contentDescription = "已选中", modifier = Modifier.size(12.dp), tint = Color.White)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = DswTheme.colors.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!release.isNullOrBlank()) {
                    Surface(shape = CircleShape, color = accent.copy(alpha = 0.14f)) {
                        Text(
                            release,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            color = accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
