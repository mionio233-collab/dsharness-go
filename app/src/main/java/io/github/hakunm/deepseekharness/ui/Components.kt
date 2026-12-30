package io.github.hakunm.deepseekharness.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

/**
 * Exact iOS Hero BrandLogo emblem (`ChatChromeAndComposer.swift:522-542`):
 * - 3-color diagonal LinearGradient fill (Chat sky->cobalt->indigo / Task violet->indigo->sky / Desktop emerald->teal->sky)
 * - Soft radial luminous halo matching iOS `.shadow(color: ..., radius: 12, y: 2)`
 */
@Composable
fun DshHeroBrandEmblem(
    size: Dp = 38.dp,
    isTaskMode: Boolean = false,
    isDesktopMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val gradientColors = when {
        isDesktopMode -> listOf(Color(0xFF34D399), Color(0xFF10B981), Color(0xFF38BDF8))
        isTaskMode -> listOf(Color(0xFF818CF8), Color(0xFF6366F1), Color(0xFF38BDF8))
        else -> listOf(Color(0xFF38BDF8), Color(0xFF3B82F6), Color(0xFF818CF8))
    }
    val glowColor = when {
        isDesktopMode -> Color(0xFF10B981)
        isTaskMode -> Color(0xFF6366F1)
        else -> Color(0xFF3B82F6)
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        // Soft ambient glow halo behind emblem (matches iOS shadow radius 12pt @ 0.38 opacity)
        Box(
            modifier = Modifier
                .size(size * 1.9f)
                .drawWithCache {
                    val center = Offset(this.size.width * 0.5f, this.size.height * 0.54f)
                    val r = this.size.minDimension * 0.5f
                    val brush = Brush.radialGradient(
                        0.0f to glowColor.copy(alpha = 0.34f),
                        0.45f to glowColor.copy(alpha = 0.16f),
                        1.0f to Color.Transparent,
                        center = center,
                        radius = r,
                    )
                    onDrawBehind {
                        drawCircle(brush = brush, radius = r, center = center)
                    }
                },
        )
        Image(
            painter = painterResource(R.drawable.ic_go_brand),
            contentDescription = "DSHarness Go",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(size)
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithCache {
                    val grad = Brush.linearGradient(
                        colors = gradientColors,
                        start = Offset.Zero,
                        end = Offset(this.size.width, this.size.height),
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(brush = grad, blendMode = BlendMode.SrcIn)
                    }
                },
        )
    }
}

@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    boxed: Boolean = true,
    tint: androidx.compose.ui.graphics.Color? = null,
) {
    if (!boxed) {
        Image(
            painter = painterResource(R.drawable.ic_go_brand),
            contentDescription = "DSHarness Go",
            modifier = modifier.size(44.dp),
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(tint ?: MaterialTheme.colorScheme.onSurface),
        )
        return
    }
    Surface(
        modifier = modifier.size(42.dp),
        shape = MaterialTheme.shapes.medium,
        color = DswTheme.colors.accentSoft,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_go_brand),
            contentDescription = "DSHarness Go",
            modifier = Modifier.fillMaxSize().padding(5.dp),
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(tint ?: DswTheme.colors.labelBluish),
        )
    }
}

@Composable
fun WarningBanner(message: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.shapes.small)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.Outlined.WarningAmber,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        Text(
            message,
            modifier = Modifier.padding(start = 10.dp),
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun StatusLabel(label: String, active: Boolean, modifier: Modifier = Modifier) {
    if (DswTheme.glass.isLiquidGlassActive) {
        io.github.hakunm.deepseekharness.ui.glass.DswGlassBadge(
            text = label,
            modifier = modifier,
            dotColor = if (active) DswTheme.colors.success else DswTheme.colors.labelCaption,
            contentColor = if (active) DswTheme.colors.success else DswTheme.colors.labelSecondary,
        )
        return
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(7.dp)
                .background(
                    if (active) DswTheme.colors.success else DswTheme.colors.labelCaption,
                    CircleShape,
                ),
        )
        Text(
            label,
            color = if (active) DswTheme.colors.success else DswTheme.colors.labelSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.padding(14.dp).size(26.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            title,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun SectionPanel(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(title),
            modifier = Modifier.padding(horizontal = 4.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        if (DswTheme.glass.isLiquidGlassActive) {
            io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.CARD,
                cornerRadius = 18.dp,
            ) {
                content()
            }
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
            ) {
                content()
            }
        }
    }
}

@Composable
fun SettingRow(
    icon: ImageVector,
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            if (value.isNotEmpty()) {
                Text(
                    value,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        trailing?.invoke(this)
    }
}
