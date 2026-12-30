package io.github.hakunm.deepseekharness.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.plugins.GoThinkingStatus
import kotlin.math.roundToInt

/** One decoded atlas; frame selection happens in drawing, without re-layout on every frame. */
@Composable
internal fun ThinkingStatusSprite(thinking: GoThinkingStatus, modifier: Modifier = Modifier) {
    val pauseAnimations = LocalPauseSpriteAnimations.current || io.github.hakunm.deepseekharness.ui.theme.DswTheme.glass.reduceMotion
    val bitmap = rememberPluginImage(thinking.imageBase64, maxPixelEdge = 0)
    Box(modifier.size(thinking.sizeDp.dp).testTag("thinking-status-sprite")) {
        if (bitmap != null) key(thinking) {
            val totalDurationMs = thinking.frameDurations.sum()
            val elapsedState = if (!pauseAnimations && totalDurationMs > 0) {
                val motion = rememberInfiniteTransition(label = "thinking-sprite")
                motion.animateFloat(
                    0f,
                    totalDurationMs.toFloat(),
                    infiniteRepeatable(tween(totalDurationMs, easing = LinearEasing)),
                    label = "thinking-sprite-clock",
                )
            } else null
            Canvas(Modifier.size(thinking.sizeDp.dp)) {
                val elapsedMs = elapsedState?.value?.toLong() ?: 0L
                val frame = thinking.frameAt(elapsedMs)
                val cell = IntSize(bitmap.width / thinking.columns, bitmap.height / thinking.rows)
                drawImage(bitmap,
                    srcOffset = IntOffset(frame % thinking.columns * cell.width, frame / thinking.columns * cell.height),
                    srcSize = cell,
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    filterQuality = FilterQuality.Medium)
            }
        }
    }
}
