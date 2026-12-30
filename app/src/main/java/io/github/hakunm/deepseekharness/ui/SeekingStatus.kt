package io.github.hakunm.deepseekharness.ui

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.ChatHistory
import io.github.hakunm.deepseekharness.plugins.GoPluginStore
import io.github.hakunm.deepseekharness.plugins.GoThinkingStatus
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.delay

/** A finished turn must never supply the clock for a newly submitted request. */
internal fun ChatHistory.activeTurnStartMillis(): Long? = events
    .lastOrNull { it.event.type == "turn/start" || it.event.type == "turn/end" }
    ?.event?.takeIf { it.type == "turn/start" && it.time > 0 }?.time

@Composable
internal fun SeekingStatus(identity: String, elapsedMillis: Long? = null, startedAt: Long? = null) {
    val fallbackElapsed by produceState(0L, identity, startedAt) {
        val initial = startedAt?.let { (System.currentTimeMillis() - it).coerceAtLeast(0) } ?: 0L
        val anchor = SystemClock.elapsedRealtime()
        while (true) {
            value = initial + SystemClock.elapsedRealtime() - anchor
            delay(1000)
        }
    }
    val seconds = ((elapsedMillis ?: fallbackElapsed).coerceAtLeast(0) / 1000)
    val duration = if (seconds < 60) stringResource(R.string.duration_seconds, seconds)
        else stringResource(R.string.duration_minutes_seconds, seconds / 60, seconds % 60)
    val context = LocalContext.current
    val store = remember(context) { GoPluginStore.get(context) }
    val plugins by store.state.collectAsState()
    val thinking = plugins.active().firstNotNullOfOrNull { it.thinking }
    SeekingStatusContent(duration, thinking)
}

@Composable
internal fun SeekingStatusContent(duration: String, thinking: GoThinkingStatus?, modifier: Modifier = Modifier) {
    // Keep both transitions independent of the one-second elapsed-time updates.
    val motion = rememberInfiniteTransition(label = "seeking-status")
    val scanProgress = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "seeking-text-scan",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (thinking == null) SeekingTail() else ThinkingStatusSprite(thinking)
        SeekingStatusText(
            thinking?.label(duration) ?: stringResource(R.string.message_seeking, duration),
            scanProgress,
            Modifier.weight(1f),
        )
    }
}

@Composable
private fun SeekingTail() {
    val motion = rememberInfiniteTransition(label = "seeking-tail")
    val angle = motion.animateFloat(-8f, 8f,
        infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "seeking-tail-sway")
    val baseBlue = if (DswTheme.colors.isLight) Color(0xFF1DA1F2) else Color(0xFF38BDF8)
    Icon(painterResource(R.drawable.ic_seeking_tail), contentDescription = null,
        modifier = Modifier.size(15.dp).graphicsLayer {
            transformOrigin = TransformOrigin(0.42f, 0.9f)
            rotationZ = angle.value
        }, tint = baseBlue)
}

@Composable
private fun SeekingStatusText(text: String, progress: State<Float>, modifier: Modifier = Modifier) {
    // Exact iOS DshSeekingStatusView cobalt-sky scanning shimmer + monospaced digits (tnum),
    // animated purely in the draw phase so 120Hz frames never recompose or re-allocate ShaderBrush.
    val base = if (DswTheme.colors.isLight) Color(0xFF1DA1F2) else Color(0xFF38BDF8)
    val deepBlue = if (DswTheme.colors.isLight) Color(0xFF0E3074) else Color(0xFF4C7FD1)
    val shimmerColors = remember(base, deepBlue) { listOf(base, deepBlue, base) }
    Text(
        text = text,
        modifier = modifier
            .graphicsLayer(compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                val phase = progress.value
                val halfBand = size.width * 0.18f
                val center = -halfBand + phase * (size.width + 2f * halfBand)
                drawRect(
                    brush = androidx.compose.ui.graphics.Brush.linearGradient(
                        colors = shimmerColors,
                        start = Offset(center - halfBand, 0f),
                        end = Offset(center + halfBand, 0f),
                    ),
                    blendMode = androidx.compose.ui.graphics.BlendMode.SrcIn,
                )
            },
        color = base,
        style = LocalTextStyle.current.copy(
            fontFeatureSettings = "tnum",
        ),
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
    )
}
