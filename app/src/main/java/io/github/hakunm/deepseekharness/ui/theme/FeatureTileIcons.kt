package io.github.hakunm.deepseekharness.ui.theme

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Three Feature Icon Styles matching ccch1mneyyy/dsh-go `tile_style_picker.dart` & `feature_tile.dart` (Image 4):
 * - 扁平双色 (DUOTONE)
 * - 极简几何 (GEOMETRIC)
 * - 玻璃渐变 (GLASSY — uses the actual 288px `assets/tiles/glassy/` WebP set with live hue-rotation!)
 */
enum class DshTileStyle(val id: String, val labelZh: String) {
    DUOTONE("duotone", "扁平双色"),
    GEOMETRIC("geometric", "极简几何"),
    GLASSY("glassy", "玻璃渐变");

    companion object {
        fun fromId(id: String?): DshTileStyle = entries.firstOrNull { it.id == id } ?: DUOTONE
    }
}

enum class DshFeatureKind(val assetName: String, val vector: ImageVector) {
    TERMINAL("terminal", Icons.Outlined.Terminal),
    AUTOMATION("automation", Icons.Outlined.Schedule),
    MODELS("models", Icons.Outlined.AutoAwesome),
    COMMUNITY("community", Icons.Outlined.Forum),
    PLUGINS("plugins", Icons.Outlined.Extension),
    WORKSPACE("workspace", Icons.Outlined.Workspaces),
    FILES("files", Icons.Outlined.FolderOpen),
    PHONE("phone", Icons.Outlined.Smartphone),
    SUBAGENTS("subagents", Icons.Outlined.Hub),
}

private fun hueRotateMatrix(degrees: Float, saturation: Float): ColorMatrix {
    val rad = Math.toRadians(degrees.toDouble())
    val c = cos(rad).toFloat()
    val s = sin(rad).toFloat()
    val luR = 0.213f
    val luG = 0.715f
    val luB = 0.072f
    val hue = ColorMatrix(
        floatArrayOf(
            luR + c * (1 - luR) + s * (-luR), luG + c * (-luG) + s * (-luG), luB + c * (-luB) + s * (1 - luB), 0f, 0f,
            luR + c * (-luR) + s * (0.143f), luG + c * (1 - luG) + s * (0.140f), luB + c * (-luB) + s * (-0.283f), 0f, 0f,
            luR + c * (-luR) + s * (-(1 - luR)), luG + c * (-luG) + s * (luG), luB + c * (1 - luB) + s * (luB), 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    )
    val sat = ColorMatrix().apply { setToSaturation(saturation.coerceIn(0.25f, 1.15f)) }
    hue.timesAssign(sat)
    return hue
}

/**
 * Renders one feature icon tile in the active (or overridden) [DshTileStyle],
 * dynamically tinted to the current [DshAccent].
 */
@Composable
internal fun DshFeatureTileIcon(
    kind: DshFeatureKind,
    size: Dp = 36.dp,
    style: DshTileStyle = DswTheme.glass.tileStyle,
    modifier: Modifier = Modifier,
) {
    val isDark = !DswTheme.colors.isLight
    val accent = DswTheme.glass.activeAccent
    val ink = accent.seedFor(isDark)
    val wash = accent.containerFor(isDark)

    when (style) {
        DshTileStyle.GLASSY -> {
            val context = LocalContext.current
            val bmp by produceState<ImageBitmap?>(null, kind.assetName) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        context.assets.open("tiles/glassy/${kind.assetName}.webp").use {
                            BitmapFactory.decodeStream(it)?.asImageBitmap()
                        }
                    }.getOrNull()
                }
            }
            val colorFilter = remember(accent.id, accent.tintHue, accent.tintChroma, isDark) {
                val deg = ((accent.tintHue - DshAccent.BASE_HUE) % 360.0).toFloat()
                val sat = accent.tintChroma.toFloat().coerceIn(0.25f, 1.0f)
                if (kotlin.math.abs(deg) < 2f && sat > 0.95f) null
                else ColorFilter.colorMatrix(hueRotateMatrix(deg, sat))
            }
            Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp!!,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                        colorFilter = colorFilter,
                    )
                } else {
                    Icon(kind.vector, null, Modifier.size(size * 0.65f), tint = ink)
                }
            }
        }
        DshTileStyle.DUOTONE -> {
            val shape = RoundedCornerShape((size.value * 0.28f).dp)
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                wash.copy(alpha = if (isDark) 0.85f else 0.96f),
                                ink.copy(alpha = if (isDark) 0.24f else 0.16f),
                            ),
                        ),
                    )
                    .border(0.75.dp, ink.copy(alpha = if (isDark) 0.30f else 0.20f), shape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = kind.vector,
                    contentDescription = null,
                    modifier = Modifier.size(size * 0.56f),
                    tint = ink,
                )
            }
        }
        DshTileStyle.GEOMETRIC -> {
            Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val pad = this.size.width * 0.10f
                    val boxW = this.size.width - pad * 2
                    val r = boxW * 0.26f
                    drawRoundRect(
                        color = ink.copy(alpha = if (isDark) 0.20f else 0.12f),
                        topLeft = Offset(pad + 2f, pad + 2f),
                        size = Size(boxW, boxW),
                        cornerRadius = CornerRadius(r, r),
                    )
                    drawRoundRect(
                        color = ink.copy(alpha = 0.85f),
                        topLeft = Offset(pad, pad),
                        size = Size(boxW, boxW),
                        cornerRadius = CornerRadius(r, r),
                        style = Stroke(width = (this.size.width * 0.055f).coerceAtLeast(1.3f)),
                    )
                }
                Icon(
                    imageVector = kind.vector,
                    contentDescription = null,
                    modifier = Modifier.size(size * 0.48f),
                    tint = ink,
                )
            }
        }
    }
}
