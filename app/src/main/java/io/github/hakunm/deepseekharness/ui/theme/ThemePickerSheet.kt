package io.github.hakunm.deepseekharness.ui.theme

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import io.github.hakunm.deepseekharness.plugins.GoPluginStore
import io.github.hakunm.deepseekharness.shared.design.DswBuiltInThemes
import io.github.hakunm.deepseekharness.shared.design.DswThemeOption
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.ui.glass.DswGlassBadge
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.pluginColor

/**
 * Clean Liquid Glass sheet handle (replaces Material3's default drag handle so
 * accessibility tooltips like "拖动手柄" never pop up visually).
 */
@Composable
fun DswGlassSheetHandle() {
    val isLight = DswTheme.colors.isLight
    Box(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(
                    if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f)
                    else Color.White.copy(alpha = 0.28f),
                ),
        )
    }
}

/**
 * Enables BOTH:
 * 1. In-app GPU RenderEffect frosted Gaussian blur behind the popup via [ModalBackdropBlurHost]
 *    (guaranteed smooth frosted bokeh on 100% of Android 12+ devices & emulators).
 * 2. Native Android 12+ compositor `FLAG_BLUR_BEHIND` on the popup Window.
 */
@Composable
fun ApplySheetWindowBlur(enabled: Boolean = !DswTheme.glass.reduceTransparency) {
    io.github.hakunm.deepseekharness.ui.glass.ModalBackdropBlurHost.RegisterBlur(enabled = enabled)
    val view = LocalView.current
    SideEffect {
        if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@SideEffect
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        runCatching {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply {
                blurBehindRadius = 48
                dimAmount = 0.24f
            }
        }
    }
}

/**
 * Resolves the unified selectable list of ALL built-in themes + installed theme/glass plugins.
 */
@Composable
fun rememberUnifiedThemeOptions(): List<DswThemeOption> {
    val context = LocalContext.current
    val pluginStore = remember { GoPluginStore.get(context) }
    val pluginState by pluginStore.state.collectAsState()
    return remember(pluginState) {
        val pluginThemes = pluginState.installed
            .filter { it.plugin.theme != null || it.plugin.glassPreset != null }
            .map { installed ->
                val p = installed.plugin
                DswThemeOption(
                    id = "plugin:${p.id}",
                    nameZh = p.name,
                    nameEn = p.name,
                    subtitleZh = p.description.ifBlank { "插件自定义主题与光学预设" },
                    subtitleEn = p.description,
                    badgeZh = if (p.glassPreset != null) "插件 v2" else "插件主题",
                    isLiquidGlass = p.glassPreset != null || true,
                    previewAccentHex = p.theme?.lightAccent ?: "#3B82F6",
                    previewGlowHex = p.glassPreset?.rimDark ?: p.theme?.darkAccent ?: "#7DD3FC",
                    previewBgLightHex = p.glassPreset?.tintLight ?: "#EDF5FF",
                    previewBgDarkHex = p.glassPreset?.tintDark ?: "#0B1526",
                    glassOverride = p.glassPreset?.toSharedOverride(),
                    isPlugin = true,
                    pluginId = p.id,
                )
            }
        DswBuiltInThemes.all + pluginThemes
    }
}

@Composable
fun activeThemeDisplayName(): String {
    val context = LocalContext.current
    val store = remember { AppearanceStore.get(context) }
    val prefs by store.state.collectAsState()
    val options = rememberUnifiedThemeOptions()
    return options.firstOrNull { it.id == prefs.selectedThemeId }?.nameZh
        ?: DswBuiltInThemes.findById(prefs.selectedThemeId).nameZh
}

/**
 * Extensible 2-column visual Theme Selection Gallery.
 * Scales seamlessly to arbitrary built-in themes and installed schemaVersion = 2 plugins.
 */
@Composable
fun DswThemeGallery(
    modifier: Modifier = Modifier,
    onSelected: ((DswThemeOption) -> Unit)? = null,
) {
    val context = LocalContext.current
    val appearanceStore = remember { AppearanceStore.get(context) }
    val pluginStore = remember { GoPluginStore.get(context) }
    val prefs by appearanceStore.state.collectAsState()
    val pluginState by pluginStore.state.collectAsState()
    val options = rememberUnifiedThemeOptions()
    val isDark = !DswTheme.colors.isLight

    fun applyThemeOption(option: DswThemeOption) {
        val pid = option.pluginId
        if (option.isPlugin && pid != null) {
            // Enable selected theme plugin, disable competing theme-only/glass plugins
            pluginState.installed
                .filter { it.enabled && it.plugin.id != pid && (it.plugin.theme != null || it.plugin.glassPreset != null) }
                .forEach { pluginStore.setEnabled(it.plugin.id, false) }
            pluginStore.setEnabled(pid, true)
            appearanceStore.selectTheme(option.id)
        } else {
            // Disable plugin glass/theme overrides when choosing a built-in theme cleanly
            pluginState.installed
                .filter { it.enabled && (it.plugin.theme != null || it.plugin.glassPreset != null) }
                .forEach { pluginStore.setEnabled(it.plugin.id, false) }
            appearanceStore.selectTheme(option.id)
        }
        onSelected?.invoke(option)
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowItems.forEach { option ->
                    val isSelected = prefs.selectedThemeId == option.id
                    ThemeOptionCard(
                        option = option,
                        selected = isSelected,
                        isDark = isDark,
                        onClick = { applyThemeOption(option) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ThemeOptionCard(
    option: DswThemeOption,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = remember(option.previewAccentHex) { pluginColor(option.previewAccentHex) }
    val glow = remember(option.previewGlowHex) { pluginColor(option.previewGlowHex) }
    val bgHex = if (isDark) option.previewBgDarkHex else option.previewBgLightHex
    val previewBg = remember(bgHex) { pluginColor(bgHex) }

    val borderColor = if (selected) accent else DswTheme.colors.borderL1
    val shape = remember { com.kyant.capsule.ContinuousRoundedRectangle(18.dp) }

    DswGlassSurface(
        modifier = modifier
            .clip(shape)
            .border(if (selected) 1.8.dp else 0.75.dp, borderColor, shape)
            .clickable(onClick = onClick),
        tier = GlassTier.CARD,
        cornerRadius = 18.dp,
        drawShadow = false,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Miniature optical swatch preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(66.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(previewBg),
            ) {
                Canvas(Modifier.matchParentSize()) {
                    if (option.isLiquidGlass) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(accent.copy(alpha = 0.55f), Color.Transparent),
                                center = Offset(size.width * 0.22f, size.height * 0.28f),
                                radius = size.width * 0.55f,
                            ),
                            radius = size.width * 0.55f,
                            center = Offset(size.width * 0.22f, size.height * 0.28f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(glow.copy(alpha = 0.48f), Color.Transparent),
                                center = Offset(size.width * 0.82f, size.height * 0.78f),
                                radius = size.width * 0.52f,
                            ),
                            radius = size.width * 0.52f,
                            center = Offset(size.width * 0.82f, size.height * 0.78f),
                        )
                    }
                    // Miniature floating glass header bar
                    val barW = size.width * 0.62f
                    val barH = 12.dp.toPx()
                    drawRoundRect(
                        color = if (option.isLiquidGlass) Color.White.copy(alpha = if (isDark) 0.16f else 0.62f)
                        else (if (isDark) Color(0xFF232529) else Color.White),
                        topLeft = Offset(8.dp.toPx(), 8.dp.toPx()),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barH / 2f, barH / 2f),
                    )
                    if (option.isLiquidGlass) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = if (isDark) 0.42f else 0.90f),
                            topLeft = Offset(8.dp.toPx(), 8.dp.toPx()),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barH / 2f, barH / 2f),
                            style = Stroke(width = 0.8.dp.toPx()),
                        )
                    }
                    // Miniature user glass bubble
                    val bubW = size.width * 0.48f
                    val bubH = 16.dp.toPx()
                    val bubX = size.width - bubW - 8.dp.toPx()
                    val bubY = size.height - bubH - 10.dp.toPx()
                    drawRoundRect(
                        color = accent.copy(alpha = if (option.isLiquidGlass) 0.34f else 0.20f),
                        topLeft = Offset(bubX, bubY),
                        size = Size(bubW, bubH),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                    )
                    drawRoundRect(
                        color = (if (option.isLiquidGlass) glow else accent).copy(alpha = 0.60f),
                        topLeft = Offset(bubX, bubY),
                        size = Size(bubW, bubH),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                        style = Stroke(width = 0.8.dp.toPx()),
                    )
                }

                // Selected checkmark badge in top-right
                if (selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Check, contentDescription = "已选中", modifier = Modifier.size(13.dp), tint = Color.White)
                    }
                } else if (option.isPlugin) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.32f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(11.dp), tint = Color.White)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        option.nameZh,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = accent.copy(alpha = 0.14f),
                        border = BorderStroke(0.5.dp, accent.copy(alpha = 0.30f)),
                    ) {
                        Text(
                            option.badgeZh,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            color = accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                    Text(
                        option.subtitleZh,
                        style = MaterialTheme.typography.labelSmall,
                        color = DswTheme.colors.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Full Theme & Appearance Sheet — directly matching ccch1mneyyy/dsh-go's 主题 page (Image 4):
 * 外观 (3 live phone cards) · 配色 (6 OKLCH presets + 自定义 + 跟随壁纸) · 功能图标 · 桌面图标 · 液态玻璃与主题插件.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DswThemePickerSheet(
    onDismiss: () -> Unit,
    onOpenFullWorkshop: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isLight = DswTheme.colors.isLight

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.34f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "主题",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DswTheme.colors.labelPrimary,
                        )
                        DswGlassBadge(
                            text = DswTheme.glass.activeAccent.labelZh,
                            dotColor = DswTheme.colors.accent,
                        )
                    }
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 580.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 10.dp),
                ) {
                    item {
                        DshThemeSettingsContent(showLiquidGlassAndPlugins = true)
                    }
                }
            }
        }
    }
}
