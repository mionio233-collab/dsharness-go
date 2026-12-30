package io.github.hakunm.deepseekharness.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.shared.design.DarkModePolicy
import io.github.hakunm.deepseekharness.shared.design.GlassIntensity
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.ui.glass.DshSwitch
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.neoruaa.glasmio.glass.LocalGlassBackdrop
import io.github.neoruaa.glasmio.ui.GlasmioCardTitle
import io.github.neoruaa.glasmio.ui.GlasmioGroupedList
import io.github.neoruaa.glasmio.ui.GlasmioSegmentedControl
import kotlinx.coroutines.delay

/**
 * Full Theme & Appearance Settings content ported directly from ccch1mneyyy/dsh-go
 * (`appearance_page.dart`, `tile_style_picker.dart`, `app_icon_picker.dart`, `hue_slider.dart` — Image 4),
 * seamlessly integrated with DSHarness Go's Apple Liquid Glass & schemaVersion = 2 plugin themes.
 */
@Composable
internal fun DshThemeSettingsContent(
    modifier: Modifier = Modifier,
    showLiquidGlassAndPlugins: Boolean = true,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val store = remember { AppearanceStore.get(context) }
    val pluginStore = remember { io.github.hakunm.deepseekharness.plugins.GoPluginStore.get(context) }
    val prefs by store.state.collectAsState()
    val isDark = !DswTheme.colors.isLight
    val activeAccent = DswTheme.glass.activeAccent
    val wallpaperSeed = remember(context) { DshAccent.wallpaperSeedColor(context) }
    var iconNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(iconNotice) {
        if (iconNotice != null) {
            delay(2500L)
            iconNotice = null
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 1. 外观 (浅色 · 深色 · 跟随系统 — exact 3 live phone preview tiles from Image 4!)
        ThemeSectionCard(title = "外观") {
            ThemeModePhonePicker(
                selected = prefs.darkModePolicy,
                accent = activeAccent,
                onSelect = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    store.setDarkModePolicy(it)
                },
            )
        }

        // 2. 配色 (6 curated OKLCH palettes + 自定义 sweep wheel + HueSlider + 跟随壁纸!)
        ThemeSectionCard(title = "配色") {
            Column(modifier = Modifier.fillMaxWidth()) {
                ThemePaletteSwatchesRow(
                    prefs = prefs,
                    isDark = isDark,
                    onSelectPreset = { id ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        pluginStore.disableThemePlugins()
                        store.selectAccentPreset(id)
                    },
                    onSelectCustom = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        pluginStore.disableThemePlugins()
                        store.selectCustomAccent()
                    },
                )

                AnimatedVisibility(
                    visible = prefs.accentSource == DshAccent.CUSTOM_ID,
                    enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
                ) {
                    CustomOklchAccentPanel(
                        customArgb = prefs.customAccentArgb,
                        isDark = isDark,
                        onPickColor = { argb ->
                            pluginStore.disableThemePlugins()
                            store.selectCustomAccent(argb)
                        },
                    )
                }

                if (wallpaperSeed != null) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 0.5.dp,
                        color = DswTheme.colors.borderL1,
                    )
                    val wpAccent = remember(wallpaperSeed) {
                        DshAccent.derive(wallpaperSeed, id = DshAccent.WALLPAPER_ID, labelZh = "壁纸")
                    }
                    val wpOn = prefs.accentSource == DshAccent.WALLPAPER_ID
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (!wpOn) pluginStore.disableThemePlugins()
                                store.setFollowWallpaper(!wpOn)
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "跟随壁纸",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = DswTheme.colors.labelPrimary,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(wpAccent.seedFor(isDark))
                                    .border(0.5.dp, DswTheme.colors.labelPrimary.copy(alpha = 0.14f), CircleShape),
                            )
                            DshSwitch(
                                checked = wpOn,
                                onCheckedChange = { on ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (on) pluginStore.disableThemePlugins()
                                    store.setFollowWallpaper(on)
                                },
                            )
                        }
                    }
                }
            }
        }

        // 3. 功能图标 (扁平双色 · 极简几何 · 玻璃渐变 — exact 3 2×2 tile previews from Image 4!)
        ThemeSectionCard(title = "功能图标") {
            ThemeTileStylePicker(
                selected = DshTileStyle.fromId(prefs.tileStyleId),
                onSelect = { style ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    store.setTileStyle(style)
                },
            )
        }

        // 4. 桌面图标 (雾蓝 · 夜幕 · 霜白 · 墨 — 4 real switchable Android launcher icons!)
        ThemeSectionCard(title = "桌面图标") {
            Column(modifier = Modifier.fillMaxWidth()) {
                ThemeAppIconPicker(
                    selected = DshLauncherIcon.fromId(prefs.launcherIconId),
                    onSelect = { icon ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        store.setLauncherIcon(icon)
                        val ok = DshLauncherIcon.apply(context, icon)
                        iconNotice = if (ok) "已切换桌面图标为「${icon.labelZh}」，回到桌面生效" else "当前桌面暂不支持切换图标"
                    },
                )
                iconNotice?.let { note ->
                    Text(
                        text = note,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        fontSize = 12.sp,
                        color = DswTheme.colors.accent,
                    )
                }
            }
        }

        // 5. 材质与主题插件 (Apple Liquid Glass presets, intensity, slim mode & schemaVersion = 2 plugins)
        if (showLiquidGlassAndPlugins) {
            ThemeSectionCard(title = "液态玻璃与主题插件") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DswThemeGallery()

                    if (prefs.isLiquidGlass) {
                        val backdrop = LocalGlassBackdrop.current
                        val intensityItems = remember {
                            listOf(
                                GlassIntensity.AIRY to "轻透",
                                GlassIntensity.BALANCED to "均衡",
                                GlassIntensity.FROSTED to "浓雾磨砂",
                            )
                        }
                        if (backdrop != null) {
                            GlasmioSegmentedControl(
                                items = intensityItems,
                                selected = prefs.glassIntensity,
                                onSelected = { store.setGlassIntensity(it) },
                                modifier = Modifier.fillMaxWidth(),
                                backdrop = backdrop,
                                height = 36.dp,
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                intensityItems.forEach { (level, label) ->
                                    val active = prefs.glassIntensity == level
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(CircleShape)
                                            .background(
                                                if (active) DswTheme.colors.accentSoft
                                                else DswTheme.colors.labelPrimary.copy(alpha = 0.05f),
                                            )
                                            .clickable { store.setGlassIntensity(level) }
                                            .padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 12.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (active) DswTheme.colors.accent else DswTheme.colors.labelSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("极简省电模式", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = DswTheme.colors.labelPrimary)
                            Text("隐藏桌宠与重型动画，降低功耗", fontSize = 11.5.sp, color = DswTheme.colors.labelSecondary)
                        }
                        DshSwitch(checked = prefs.slimMode, onCheckedChange = { store.setSlimMode(it) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val isDark = !DswTheme.colors.isLight
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (DswTheme.glass.isLiquidGlassActive) {
            GlasmioCardTitle(title = title)
            GlasmioGroupedList(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        } else {
            Text(
                text = title,
                modifier = Modifier.padding(horizontal = 4.dp),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = DswTheme.colors.labelSecondary,
            )
            val shape = RoundedCornerShape(22.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(if (isDark) Color(0xFF232730) else Color.White)
                    .border(0.75.dp, DswTheme.colors.borderL1, shape),
            ) {
                content()
            }
        }
    }
}

/**
 * 3 miniature live-rendered phone tiles matching dsh-go `ThemeModePicker` + `_PhonePainter` (Image 4 top card).
 */
@Composable
private fun ThemeModePhonePicker(
    selected: DarkModePolicy,
    accent: DshAccent,
    onSelect: (DarkModePolicy) -> Unit,
) {
    val modes = remember {
        listOf(
            DarkModePolicy.LIGHT to "浅色",
            DarkModePolicy.DARK to "深色",
            DarkModePolicy.SYSTEM to "跟随系统",
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        modes.forEach { (policy, label) ->
            val isChosen = selected == policy
            val ringAlpha by animateFloatAsState(if (isChosen) 1f else 0f, tween(180), label = "mode-ring")
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(policy) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.80f)
                        .border(
                            width = 2.dp,
                            color = DswTheme.colors.accent.copy(alpha = ringAlpha),
                            shape = RoundedCornerShape(16.dp),
                        )
                        .padding(4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(0.5.dp, DswTheme.colors.borderL2, RoundedCornerShape(12.dp)),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        fun drawMiniPhone(dark: Boolean) {
                            val w = size.width
                            val h = size.height
                            val unit = w / 100f
                            val top = accent.backdropTop(dark)
                            val bottom = accent.backdropBottom(dark)
                            drawRect(Brush.verticalGradient(listOf(top, bottom)))
                            // Dual glows
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(accent.glowFor(dark).copy(alpha = if (dark) 0.34f else 0.42f), Color.Transparent),
                                    center = Offset(w * 0.92f, 0f),
                                    radius = h * 0.70f,
                                ),
                                radius = h * 0.70f,
                                center = Offset(w * 0.92f, 0f),
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(accent.hazeFor(dark).copy(alpha = if (dark) 0.28f else 0.34f), Color.Transparent),
                                    center = Offset(0f, h),
                                    radius = h * 0.62f,
                                ),
                                radius = h * 0.62f,
                                center = Offset(0f, h),
                            )
                            val glassFill = if (dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.78f)
                            val ink = if (dark) Color.White.copy(alpha = 0.28f) else Color(0xFF1E232E).copy(alpha = 0.20f)
                            // Header capsule
                            drawRoundRect(
                                color = glassFill,
                                topLeft = Offset((w - 44 * unit) / 2f, 8 * unit),
                                size = Size(44 * unit, 9 * unit),
                                cornerRadius = CornerRadius(99f, 99f),
                            )
                            // User bubble
                            drawRoundRect(
                                color = accent.bubbleFor(dark),
                                topLeft = Offset(w - 58 * unit, 30 * unit),
                                size = Size(46 * unit, 15 * unit),
                                cornerRadius = CornerRadius(6 * unit, 6 * unit),
                            )
                            drawRoundRect(
                                color = ink,
                                topLeft = Offset(w - 50 * unit, 35.5f * unit),
                                size = Size(30 * unit, 4 * unit),
                                cornerRadius = CornerRadius(99f, 99f),
                            )
                            // Reply bars
                            drawRoundRect(color = ink, topLeft = Offset(12 * unit, 54 * unit), size = Size(66 * unit, 4.5f * unit), cornerRadius = CornerRadius(99f, 99f))
                            drawRoundRect(color = ink, topLeft = Offset(12 * unit, 63 * unit), size = Size(76 * unit, 4.5f * unit), cornerRadius = CornerRadius(99f, 99f))
                            drawRoundRect(color = ink, topLeft = Offset(12 * unit, 72 * unit), size = Size(48 * unit, 4.5f * unit), cornerRadius = CornerRadius(99f, 99f))
                            // Composer pill + accent send dot
                            val compH = 15 * unit
                            val compY = h - 8 * unit - compH
                            drawRoundRect(
                                color = glassFill,
                                topLeft = Offset(8 * unit, compY),
                                size = Size(w - 16 * unit, compH),
                                cornerRadius = CornerRadius(99f, 99f),
                            )
                            drawCircle(
                                color = accent.seedFor(dark),
                                radius = compH / 2f - 2.5f * unit,
                                center = Offset(w - 8 * unit - compH / 2f, compY + compH / 2f),
                            )
                        }

                        when (policy) {
                            DarkModePolicy.LIGHT -> drawMiniPhone(dark = false)
                            DarkModePolicy.DARK -> drawMiniPhone(dark = true)
                            DarkModePolicy.SYSTEM -> {
                                drawMiniPhone(dark = false)
                                clipRect(left = size.width / 2f) {
                                    drawMiniPhone(dark = true)
                                }
                            }
                        }
                    }
                }
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isChosen) DswTheme.colors.accent else DswTheme.colors.labelSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 7 color swatches in one crisp row (6 curated OKLCH presets + 自定义 sweep wheel) matching Image 4!
 */
@Composable
private fun ThemePaletteSwatchesRow(
    prefs: AppearancePreferences,
    isDark: Boolean,
    onSelectPreset: (String) -> Unit,
    onSelectCustom: () -> Unit,
) {
    val wheelColors = remember(isDark) { DshAccent.hueWheelColors(isDark) }
    val customColor = remember(prefs.customAccentArgb, isDark) {
        DshAccent.guardedSeed(Color(prefs.customAccentArgb), isDark)
    }
    val holeColor = if (isDark) Color(0xFF1E2430) else Color(0xFFF6F9FE)

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        DshAccent.presets.forEach { preset ->
            val selected = prefs.accentSource == "preset" && prefs.accentPresetId == preset.id
            PaletteSwatchItem(
                label = preset.labelZh,
                color = preset.seedFor(isDark),
                selected = selected,
                wheelColors = null,
                holeColor = holeColor,
                onClick = { onSelectPreset(preset.id) },
                modifier = Modifier.weight(1f),
            )
        }
        PaletteSwatchItem(
            label = "自定义",
            color = customColor,
            selected = prefs.accentSource == DshAccent.CUSTOM_ID,
            wheelColors = wheelColors,
            holeColor = holeColor,
            onClick = onSelectCustom,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PaletteSwatchItem(
    label: String,
    color: Color,
    selected: Boolean,
    wheelColors: List<Color>?,
    holeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ringAlpha by animateFloatAsState(if (selected) 1f else 0f, tween(180), label = "swatch-ring")
    val edge = DswTheme.colors.labelPrimary.copy(alpha = 0.10f)
    Column(
        modifier = modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(38.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = 13.5.dp.toPx()
            if (ringAlpha > 0.01f) {
                drawCircle(
                    color = color.copy(alpha = ringAlpha),
                    radius = r + 3.5.dp.toPx(),
                    center = c,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
            if (wheelColors == null) {
                drawCircle(color = color, radius = r, center = c)
            } else {
                drawCircle(brush = Brush.sweepGradient(wheelColors, center = c), radius = r, center = c)
                drawCircle(color = holeColor, radius = r * 0.62f, center = c)
                drawCircle(color = color, radius = r * 0.44f, center = c)
            }
            drawCircle(color = edge, radius = r, center = c, style = Stroke(width = 0.6.dp.toPx()))
        }
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) DswTheme.colors.accent else DswTheme.colors.labelSecondary,
            maxLines = 1,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Expandable OKLCH Hue Slider + 6 curated suggestion chips matching dsh-go `CustomAccentPanel` & `HueSlider`.
 */
@Composable
private fun CustomOklchAccentPanel(
    customArgb: Int,
    isDark: Boolean,
    onPickColor: (Int) -> Unit,
) {
    val wheelColors = remember(isDark) { DshAccent.hueWheelColors(isDark) }
    var hue by remember(customArgb) { mutableFloatStateOf(DshOklch.fromColor(Color(customArgb)).h.toFloat()) }
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    val knobColor = if (isDark) Color(0xFFE6E9F0) else Color.White
    val currentColor = remember(hue, isDark) { DshAccent.guardedSeed(DshAccent.hueColor(hue.toDouble()), isDark) }

    fun commitX(x: Float) {
        val pad = 13f
        val frac = ((x - pad) / (trackWidthPx - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val nextHue = frac * 360f
        hue = nextHue
        onPickColor(DshAccent.hueColor(nextHue.toDouble()).toArgb())
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(Unit) {
                    detectTapGestures { offset -> commitX(offset.x) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        commitX(change.position.x)
                    }
                },
        ) {
            val knobR = 13.dp.toPx()
            val trackH = 12.dp.toPx()
            val trackTop = (size.height - trackH) / 2f
            drawRoundRect(
                brush = Brush.horizontalGradient(wheelColors),
                topLeft = Offset(knobR - trackH / 2f, trackTop),
                size = Size(size.width - 2 * knobR + trackH, trackH),
                cornerRadius = CornerRadius(99f, 99f),
            )
            val cx = knobR + (hue / 360f).coerceIn(0f, 1f) * (size.width - 2 * knobR)
            val cy = size.height / 2f
            drawCircle(color = Color.Black.copy(alpha = 0.22f), radius = knobR + 1.5.dp.toPx(), center = Offset(cx, cy + 1.dp.toPx()))
            drawCircle(color = knobColor, radius = knobR, center = Offset(cx, cy))
            drawCircle(color = currentColor, radius = knobR - 3.5.dp.toPx(), center = Offset(cx, cy))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            DshAccent.customSuggestions.forEach { (sHue, sChroma, _) ->
                val raw = remember(sHue, sChroma) { DshAccent.hueColor(sHue, sChroma) }
                val guarded = remember(raw, isDark) { DshAccent.guardedSeed(raw, isDark) }
                val chosen = raw.toArgb() == customArgb
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable {
                            hue = sHue.toFloat()
                            onPickColor(raw.toArgb())
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val r = 10.dp.toPx()
                        if (chosen) {
                            drawCircle(color = guarded, radius = r + 3.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
                        }
                        drawCircle(color = guarded, radius = r, center = c)
                    }
                }
            }
        }
    }
}

/**
 * 3 square 2×2 Feature Icon Style previews matching dsh-go `TileStylePicker` (Image 4 bottom card):
 * 扁平双色 · 极简几何 · 玻璃渐变
 */
@Composable
private fun ThemeTileStylePicker(
    selected: DshTileStyle,
    onSelect: (DshTileStyle) -> Unit,
) {
    val isDark = !DswTheme.colors.isLight
    val sample = remember {
        listOf(
            DshFeatureKind.TERMINAL,
            DshFeatureKind.AUTOMATION,
            DshFeatureKind.MODELS,
            DshFeatureKind.COMMUNITY,
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DshTileStyle.entries.forEach { style ->
            val isChosen = selected == style
            val cardShape = RoundedCornerShape(16.dp)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(style) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(cardShape)
                        .background(
                            if (isDark) Color.White.copy(alpha = 0.05f)
                            else Color(0xFF0F172A).copy(alpha = 0.04f),
                        )
                        .border(
                            width = if (isChosen) 2.dp else 1.dp,
                            color = if (isChosen) DswTheme.colors.accent else DswTheme.colors.borderL2,
                            shape = cardShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DshFeatureTileIcon(sample[0], size = 28.dp, style = style)
                            DshFeatureTileIcon(sample[1], size = 28.dp, style = style)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DshFeatureTileIcon(sample[2], size = 28.dp, style = style)
                            DshFeatureTileIcon(sample[3], size = 28.dp, style = style)
                        }
                    }
                }
                Text(
                    text = style.labelZh,
                    fontSize = 12.sp,
                    fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isChosen) DswTheme.colors.accent else DswTheme.colors.labelSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 4 switchable App Launcher Icons matching dsh-go `AppIconPicker`:
 * 雾蓝 · 夜幕 · 霜白 · 墨
 */
@Composable
private fun ThemeAppIconPicker(
    selected: DshLauncherIcon,
    onSelect: (DshLauncherIcon) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DshLauncherIcon.entries.forEach { icon ->
            val isChosen = selected == icon
            val ringAlpha by animateFloatAsState(if (isChosen) 1f else 0f, tween(180), label = "app-icon-ring")
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(icon) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .border(2.dp, DswTheme.colors.accent.copy(alpha = ringAlpha), RoundedCornerShape(18.dp))
                        .padding(4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.linearGradient(listOf(icon.gradTop, icon.gradBottom)))
                        .border(0.6.dp, DswTheme.colors.labelPrimary.copy(alpha = 0.10f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_go_brand),
                        contentDescription = icon.labelZh,
                        modifier = Modifier.size(36.dp),
                        colorFilter = ColorFilter.tint(icon.glyphColor),
                    )
                }
                Text(
                    text = icon.labelZh,
                    fontSize = 12.sp,
                    fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isChosen) DswTheme.colors.accent else DswTheme.colors.labelSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}
