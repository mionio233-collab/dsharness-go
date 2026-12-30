package io.github.hakunm.deepseekharness.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Create
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DirectionsBike
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import com.kyant.capsule.ContinuousCapsule
import com.kyant.capsule.ContinuousRoundedRectangle
import io.github.hakunm.deepseekharness.ui.AccountAvatar
import io.github.hakunm.deepseekharness.ui.Brand
import io.github.hakunm.deepseekharness.ui.ModelBrandBadge
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope
import io.github.hakunm.deepseekharness.ui.glass.resolveGlasmioBackdrop
import io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.neoruaa.glasmio.glass.progressiveBlurBackdrop
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.ui.GlasmioMenu
import io.github.neoruaa.glasmio.ui.GlasmioMenuItem
import io.github.neoruaa.glasmio.ui.GlasmioSegmentedControl

/**
 * Minimal 2-line Apple/Gemini menu icon (`=`).
 */
@Composable
private fun MinimalMenuLines(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(18.dp)) {
        val stroke = 1.75.dp.toPx()
        val left = size.width * 0.14f
        val right = size.width * 0.86f
        val y1 = size.height * 0.36f
        val y2 = size.height * 0.64f
        drawLine(tint, Offset(left, y1), Offset(right, y1), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(left, y2), Offset(right, y2), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

/**
 * Gemini-parity dashed circle + pen nib Temporary Chat icon.
 */
@Composable
internal fun DshDashedTempChatIcon(
    tint: Color,
    active: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val strokeColor = if (active) DswTheme.colors.accent else tint
    Canvas(modifier.size(20.dp)) {
        val stroke = 1.65.dp.toPx()
        val r = size.minDimension * 0.42f
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        drawCircle(
            color = strokeColor,
            radius = r,
            center = center,
            style = Stroke(
                width = stroke,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.8.dp.toPx()), 0f),
            ),
        )
        // Pen diagonal line inside dashed ring
        val p1 = Offset(center.x - r * 0.36f, center.y + r * 0.36f)
        val p2 = Offset(center.x + r * 0.42f, center.y - r * 0.42f)
        drawLine(strokeColor, p1, p2, strokeWidth = stroke * 1.15f, cap = StrokeCap.Round)
        drawCircle(strokeColor, radius = stroke * 0.55f, center = p1)
    }
}

/**
 * Gemini-parity speaking side-profile + 2 soundwave arcs icon for Real-Time Live Voice.
 */
@Composable
internal fun DshLiveVoiceIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(20.dp)) {
        val stroke = 1.75.dp.toPx()
        val w = size.width
        val h = size.height
        val profile = Path().apply {
            moveTo(w * 0.24f, h * 0.16f)
            cubicTo(w * 0.44f, h * 0.16f, w * 0.50f, h * 0.30f, w * 0.48f, h * 0.42f)
            lineTo(w * 0.55f, h * 0.51f)
            lineTo(w * 0.47f, h * 0.56f)
            cubicTo(w * 0.47f, h * 0.67f, w * 0.42f, h * 0.72f, w * 0.34f, h * 0.74f)
            lineTo(w * 0.34f, h * 0.84f)
            moveTo(w * 0.18f, h * 0.84f)
            lineTo(w * 0.44f, h * 0.84f)
        }
        drawPath(profile, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round))
        // Inner wave arc
        drawArc(
            color = tint,
            startAngle = -42f,
            sweepAngle = 84f,
            useCenter = false,
            topLeft = Offset(w * 0.48f, h * 0.30f),
            size = androidx.compose.ui.geometry.Size(w * 0.24f, h * 0.38f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        // Outer wave arc
        drawArc(
            color = tint,
            startAngle = -48f,
            sweepAngle = 96f,
            useCenter = false,
            topLeft = Offset(w * 0.58f, h * 0.20f),
            size = androidx.compose.ui.geometry.Size(w * 0.32f, h * 0.58f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

/**
 * Serene Apple iOS 26 / Gemini-parity floating top bar with genuine optical progressive top blur:
 * - Empty Hero screen: `(=)   [icon] Model ⌄           (dashed-pen) (Avatar)`
 * - Active Conversation: `(=)   [icon] Model ⌄         ( ✎ | ⋯ )` merged glass pill
 * - Optional centered floating Workspace Capsule (`📁 Download`) anchored right beneath the top row.
 */
@Composable
internal fun DshFloatingChatHeader(
    title: String,
    statusText: String,
    statusDotColor: Color,
    modelBrand: Brand?,
    modelShortLabel: String,
    reasoningShortLabel: String?,
    onOpenSidebar: (() -> Unit)?,
    onTitleClick: () -> Unit,
    onModelClick: () -> Unit,
    onTrailingAction: () -> Unit,
    trailingIsNewChat: Boolean,
    onSecondaryTrailingAction: (() -> Unit)? = null,
    scrolledUnder: Boolean = false,
    extraLeading: (@Composable () -> Unit)? = null,
    isTemporaryChat: Boolean = false,
    onToggleTemporaryChat: (() -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
    onNewChatAction: (() -> Unit)? = null,
    workspacePillLabel: String? = null,
    onWorkspacePillClick: (() -> Unit)? = null,
    isTaskEmpty: Boolean = false,
    topRightBlurPulse: Boolean = false,
    modelPopoverExpanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val isLight = DswTheme.colors.isLight
    val reduceMotion = DswTheme.glass.reduceMotion
    val statusTop = androidx.compose.foundation.layout.WindowInsets.statusBars
        .asPaddingValues()
        .calculateTopPadding()
    val veilIntensity by animateFloatAsState(
        targetValue = if (scrolledUnder) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "header-progressive-blur-intensity",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (modelPopoverExpanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f),
        label = "header-chevron-rot",
    )
    // iOS ChatChromeAndComposer.swift:237-397 Liquid Glass Droplet Morphing (TemporaryChat <-> Avatar)
    val tempDropletProgress by animateFloatAsState(
        targetValue = if (isTaskEmpty) 0f else 1f,
        animationSpec = if (reduceMotion) tween(140) else spring(dampingRatio = 0.74f, stiffness = 260f),
        label = "header-temp-droplet",
    )
    val avatarPulseScale by animateFloatAsState(
        targetValue = if (topRightBlurPulse && !reduceMotion) 1.07f else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
        label = "header-avatar-pulse-scale",
    )
    val avatarPulseBlur by animateDpAsState(
        targetValue = if (topRightBlurPulse && !reduceMotion && !DswTheme.glass.reduceTransparency) 4.8.dp else 0.dp,
        animationSpec = tween(durationMillis = 160),
        label = "header-avatar-pulse-blur",
    )
    var moreMenuOpen by remember { mutableStateOf(false) }
    val fgBackdrop = resolveGlasmioBackdrop(GlassBackdropScope.FOREGROUND)
    val useGlasmioProgressive = DswTheme.glass.isLiquidGlassActive &&
        !DswTheme.glass.reduceTransparency &&
        fgBackdrop != null
    val mistBase = if (isLight) Color.White else Color(0xFF070C17)

    Box(modifier = modifier.fillMaxWidth()) {
        // Optical progressive top blur veil strictly scoped to the header band (`statusTop + 60.dp`)
        // so scrolled messages feather cleanly beneath the floating chrome while the first visible
        // message (`statusTop + 82.dp`) stays 100% razor-sharp!
        if (veilIntensity > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(statusTop + 60.dp)
                    .then(
                        if (useGlasmioProgressive && fgBackdrop != null) {
                            Modifier.progressiveBlurBackdrop(
                                backdrop = fgBackdrop,
                                active = true,
                                alpha = { veilIntensity },
                                maxRadius = 18.dp,
                            )
                        } else {
                            Modifier.background(
                                Brush.verticalGradient(
                                    0.00f to mistBase.copy(alpha = 0.88f * veilIntensity),
                                    0.52f to mistBase.copy(alpha = 0.63f * veilIntensity),
                                    0.82f to mistBase.copy(alpha = 0.16f * veilIntensity),
                                    1.00f to Color.Transparent,
                                ),
                            )
                        },
                    )
                    .background(
                        Brush.verticalGradient(
                            0.00f to mistBase.copy(alpha = (if (isLight) 0.22f else 0.28f) * veilIntensity),
                            0.55f to mistBase.copy(alpha = (if (isLight) 0.08f else 0.12f) * veilIntensity),
                            0.78f to Color.Transparent,
                        ),
                    ),
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (!workspacePillLabel.isNullOrBlank()) 8.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 1. Left Circular Crystal Glass Menu Button (=)
                if (onOpenSidebar != null) {
                    DswGlassButton(
                        onClick = onOpenSidebar,
                        tier = GlassTier.CHROME,
                        cornerRadius = 100.dp,
                        backdropScope = GlassBackdropScope.FOREGROUND,
                        modifier = Modifier.size(42.dp).semantics { contentDescription = "打开导航" },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        MinimalMenuLines(tint = DswTheme.colors.labelPrimary)
                    }
                }

                // 2. Clean Borderless Vendor-Icon Model + Effort Selector (+ mini-icon Temporary Chat sub-banner!)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onModelClick)
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .semantics { contentDescription = "选择模型与推理等级" },
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (isTemporaryChat) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            DshDashedTempChatIcon(
                                tint = DswTheme.colors.accent,
                                active = true,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "临时对话 · 不保存记录",
                                color = DswTheme.colors.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ModelBrandBadge(brand = modelBrand, size = 18.dp)
                        Text(
                            text = modelShortLabel,
                            color = DswTheme.colors.labelPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!reasoningShortLabel.isNullOrBlank()) {
                            Text(
                                text = reasoningShortLabel,
                                color = DswTheme.colors.labelSecondary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                        SfIcon(
                            systemName = "chevron.down",
                            contentDescription = null,
                            size = 11.dp,
                            tint = DswTheme.colors.labelSecondary,
                            modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
                        )
                    }
                }

                extraLeading?.invoke()

                // 3. Right Gemini/iOS-Parity Controls:
                //    - Empty Hero: Temporary Chat orb (morphs/melts into Avatar in Task mode!) + Circular User Avatar
                //    - Active Chat: Merged Liquid Glass Pill `( New Chat ✎ | More ⋯ )` tinted when Temporary Chat active
                if (!trailingIsNewChat) {
                    val density = LocalDensity.current
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (onToggleTemporaryChat != null && tempDropletProgress > 0.01f) {
                            val slidePx = with(density) { (54.dp * (1f - tempDropletProgress)).toPx() }
                            val scaleVal = 0.28f + 0.72f * tempDropletProgress
                            DswGlassButton(
                                onClick = { if (!isTaskEmpty) onToggleTemporaryChat() },
                                enabled = !isTaskEmpty,
                                tier = GlassTier.CHROME,
                                cornerRadius = 100.dp,
                                tintColor = if (isTemporaryChat) DswTheme.colors.accent.copy(alpha = 0.20f) else null,
                                backdropScope = GlassBackdropScope.FOREGROUND,
                                modifier = Modifier
                                    .size(42.dp)
                                    .zIndex(1f)
                                    .graphicsLayer {
                                        translationX = slidePx
                                        scaleX = scaleVal
                                        scaleY = scaleVal
                                        alpha = tempDropletProgress.coerceIn(0f, 1f)
                                    }
                                    .semantics { contentDescription = "临时对话" },
                                contentPadding = PaddingValues(0.dp),
                            ) {
                                DshDashedTempChatIcon(
                                    tint = DswTheme.colors.labelPrimary,
                                    active = isTemporaryChat,
                                )
                            }
                        }
                        DswGlassSurface(
                            modifier = Modifier
                                .size(42.dp)
                                .zIndex(2f)
                                .graphicsLayer {
                                    scaleX = avatarPulseScale
                                    scaleY = avatarPulseScale
                                }
                                .then(
                                    if (avatarPulseBlur > 0.2.dp) Modifier.blur(avatarPulseBlur, BlurredEdgeTreatment.Unbounded)
                                    else Modifier,
                                )
                                .clip(CircleShape)
                                .clickable { (onOpenAccount ?: onTitleClick).invoke() }
                                .semantics { contentDescription = "账号与设置" },
                            tier = GlassTier.CHROME,
                            cornerRadius = 100.dp,
                            backdropScope = GlassBackdropScope.FOREGROUND,
                            contentAlignment = Alignment.Center,
                            drawShadow = true,
                        ) {
                            AccountAvatar(Modifier.size(36.dp))
                        }
                    }
                } else {
                    val moreItemCount = 1 +
                        (if (onSecondaryTrailingAction != null) 1 else 0) +
                        (if (onWorkspacePillClick != null) 1 else 0) +
                        (if (onToggleTemporaryChat != null) 1 else 0) +
                        (if (onOpenAccount != null) 1 else 0)
                    val workbenchTitle = stringResource(R.string.workbench_title)
                    Box {
                        DswGlassSurface(
                            modifier = Modifier.height(42.dp),
                            tier = GlassTier.CHROME,
                            cornerRadius = 100.dp,
                            tintOverride = if (isTemporaryChat) DswTheme.colors.accent.copy(alpha = 0.22f) else null,
                            backdropScope = GlassBackdropScope.FOREGROUND,
                            drawShadow = true,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            if (isTemporaryChat && onToggleTemporaryChat != null) {
                                                onToggleTemporaryChat()
                                            } else {
                                                (onNewChatAction ?: onTrailingAction).invoke()
                                            }
                                        }
                                        .semantics { contentDescription = if (isTemporaryChat) "退出临时对话" else "新对话" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isTemporaryChat) {
                                        DshDashedTempChatIcon(
                                            tint = DswTheme.colors.labelPrimary,
                                            active = true,
                                        )
                                    } else {
                                        SfIcon(
                                            systemName = "square.and.pencil",
                                            contentDescription = null,
                                            size = 17.dp,
                                            tint = DswTheme.colors.labelPrimary,
                                        )
                                    }
                                }
                                if (DswTheme.glass.isLiquidGlassActive && fgBackdrop != null) {
                                    GlasmioMenu(
                                        expanded = moreMenuOpen,
                                        onExpandedChange = { moreMenuOpen = it },
                                        itemCount = moreItemCount,
                                        backdrop = fgBackdrop,
                                        anchor = { open ->
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .clickable(onClick = open)
                                                    .semantics { contentDescription = "更多选项" },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                SfIcon(
                                                    systemName = "ellipsis",
                                                    contentDescription = null,
                                                    size = 18.dp,
                                                    tint = DswTheme.colors.labelPrimary,
                                                )
                                            }
                                        },
                                    ) { menuBackdrop, close ->
                                        GlasmioMenuItem(
                                            title = workbenchTitle,
                                            onClick = { close(); onTitleClick() },
                                            systemName = "slider.horizontal.3",
                                            backdrop = menuBackdrop,
                                        )
                                        if (onSecondaryTrailingAction != null) {
                                            GlasmioMenuItem(
                                                title = "外观与主题",
                                                onClick = { close(); onSecondaryTrailingAction() },
                                                systemName = "paintpalette",
                                                backdrop = menuBackdrop,
                                            )
                                        }
                                        if (onWorkspacePillClick != null) {
                                            GlasmioMenuItem(
                                                title = "切换工作区文件夹",
                                                onClick = { close(); onWorkspacePillClick() },
                                                systemName = "folder",
                                                backdrop = menuBackdrop,
                                            )
                                        }
                                        if (onToggleTemporaryChat != null) {
                                            GlasmioMenuItem(
                                                title = if (isTemporaryChat) "退出临时对话" else "开启临时对话",
                                                onClick = { close(); onToggleTemporaryChat() },
                                                systemName = "bubble.left",
                                                backdrop = menuBackdrop,
                                            )
                                        }
                                        if (onOpenAccount != null) {
                                            GlasmioMenuItem(
                                                title = "账号与设置",
                                                onClick = { close(); onOpenAccount() },
                                                systemName = "person.crop.circle",
                                                backdrop = menuBackdrop,
                                            )
                                        }
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .clickable { moreMenuOpen = true }
                                            .semantics { contentDescription = "更多选项" },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.MoreHoriz,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = DswTheme.colors.labelPrimary,
                                        )
                                    }
                                }
                            }
                        }
                        if (!DswTheme.glass.isLiquidGlassActive || fgBackdrop == null) {
                            DropdownMenu(
                                expanded = moreMenuOpen,
                                onDismissRequest = { moreMenuOpen = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(workbenchTitle) },
                                    leadingIcon = { Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)) },
                                    onClick = { moreMenuOpen = false; onTitleClick() },
                                )
                                if (onSecondaryTrailingAction != null) {
                                    DropdownMenuItem(
                                        text = { Text("外观与主题") },
                                        leadingIcon = { Icon(Icons.Outlined.Palette, null, Modifier.size(18.dp)) },
                                        onClick = { moreMenuOpen = false; onSecondaryTrailingAction() },
                                    )
                                }
                                if (onWorkspacePillClick != null) {
                                    DropdownMenuItem(
                                        text = { Text("切换工作区文件夹") },
                                        leadingIcon = { Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp)) },
                                        onClick = { moreMenuOpen = false; onWorkspacePillClick() },
                                    )
                                }
                                if (onToggleTemporaryChat != null) {
                                    DropdownMenuItem(
                                        text = { Text(if (isTemporaryChat) "退出临时对话" else "开启临时对话") },
                                        leadingIcon = { Icon(Icons.Outlined.AddComment, null, Modifier.size(18.dp)) },
                                        onClick = { moreMenuOpen = false; onToggleTemporaryChat() },
                                    )
                                }
                                if (onOpenAccount != null) {
                                    DropdownMenuItem(
                                        text = { Text("账号与设置") },
                                        leadingIcon = { Icon(Icons.Outlined.Person, null, Modifier.size(18.dp)) },
                                        onClick = { moreMenuOpen = false; onOpenAccount() },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Centered Floating Workspace Capsule anchored cleanly beneath top bar (iOS ChatChromeAndComposer parity)
            AnimatedVisibility(
                visible = !workspacePillLabel.isNullOrBlank() && !modelPopoverExpanded,
                enter = fadeIn(tween(200)) + scaleIn(tween(220), initialScale = 0.94f),
                exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.94f),
            ) {
                DswGlassSurface(
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .clip(CircleShape)
                        .clickable(enabled = onWorkspacePillClick != null) { onWorkspacePillClick?.invoke() },
                    tier = GlassTier.PILL,
                    cornerRadius = 100.dp,
                    backdropScope = GlassBackdropScope.FOREGROUND,
                    drawShadow = true,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        SfIcon(
                            systemName = "folder",
                            contentDescription = null,
                            size = 15.dp,
                            tint = DswTheme.colors.labelPrimary,
                        )
                        Text(
                            text = workspacePillLabel.orEmpty(),
                            color = DswTheme.colors.labelPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Centered, animated Liquid Glass Scroll-to-Bottom droplet button:
 * - Spring slide + scale + fade choreography on enter & exit
 * - Tactile press scale spring + live subtle downward breathing chevron bob while streaming
 * - True foreground-refracting Liquid Glass optical lens (`GlassTier.PILL`)
 */
@Composable
internal fun DshScrollToBottomButton(
    visible: Boolean,
    streaming: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = DswTheme.glass.reduceMotion
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(180)) +
            slideInVertically(spring(dampingRatio = 0.72f, stiffness = 420f)) { it / 2 } +
            scaleIn(spring(dampingRatio = 0.70f, stiffness = 420f), initialScale = 0.72f),
        exit = fadeOut(tween(140)) +
            slideOutVertically(tween(160)) { it / 2 } +
            scaleOut(tween(150), targetScale = 0.74f),
    ) {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val pressScale by animateFloatAsState(
            targetValue = if (pressed) 0.88f else 1f,
            animationSpec = spring(dampingRatio = 0.65f, stiffness = 550f),
            label = "scroll-bottom-press-scale",
        )
        val chevronBobState = if (reduceMotion) null else {
            val infinite = rememberInfiniteTransition(label = "scroll-bottom-bob")
            infinite.animateFloat(
                initialValue = -0.8f,
                targetValue = if (streaming) 2.4f else 1.3f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = if (streaming) 720 else 1350, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "scroll-bottom-bob-y",
            )
        }

        DswGlassButton(
            onClick = onClick,
            modifier = Modifier
                .size(42.dp)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .semantics { contentDescription = "回到底部" },
            tier = GlassTier.PILL,
            cornerRadius = 100.dp,
            backdropScope = GlassBackdropScope.FOREGROUND,
            contentPadding = PaddingValues(0.dp),
        ) {
            SfIcon(
                systemName = "chevron.down",
                contentDescription = stringResource(R.string.scroll_to_bottom),
                size = 16.dp,
                tint = if (streaming) DswTheme.colors.accent else DswTheme.colors.labelPrimary,
                modifier = Modifier.graphicsLayer {
                    translationY = (chevronBobState?.value ?: 0f).dp.toPx()
                },
            )
        }
    }
}

private fun starterIconForKey(iconKey: String): ImageVector = when (iconKey) {
    "quiz" -> Icons.Outlined.Quiz
    "school" -> Icons.Outlined.School
    "book" -> Icons.Outlined.Book
    "psychology" -> Icons.Outlined.Psychology
    "science" -> Icons.Outlined.Science
    "edit" -> Icons.Outlined.Create
    "auto_fix" -> Icons.Outlined.AutoFixHigh
    "format_quote" -> Icons.Outlined.FormatQuote
    "mail" -> Icons.Outlined.Email
    "notes" -> Icons.Outlined.Notes
    "campaign" -> Icons.Outlined.Campaign
    "lightbulb" -> Icons.Outlined.Lightbulb
    "sparkles" -> Icons.Outlined.AutoAwesome
    "trending_up" -> Icons.Outlined.TrendingUp
    "compare" -> Icons.Outlined.CompareArrows
    "build" -> Icons.Outlined.Build
    "code" -> Icons.Outlined.Code
    "memory" -> Icons.Outlined.Memory
    "wifi" -> Icons.Outlined.Wifi
    "terminal" -> Icons.Outlined.Terminal
    "restaurant" -> Icons.Outlined.Restaurant
    "flight" -> Icons.Outlined.Flight
    "local_cafe" -> Icons.Outlined.LocalCafe
    "directions_walk" -> Icons.Outlined.DirectionsWalk
    "map" -> Icons.Outlined.Map
    "description" -> Icons.Outlined.Description
    "table_chart" -> Icons.Outlined.TableChart
    "slideshow" -> Icons.Outlined.Slideshow
    "calendar_today" -> Icons.Outlined.CalendarToday
    "brush" -> Icons.Outlined.Brush
    "bicycle" -> Icons.Outlined.DirectionsBike
    else -> Icons.Outlined.AutoAwesome
}

/**
 * Serene borderless Gemini/iOS-parity dynamic vertical starter prompt rows:
 * Distinct minimal icons + 16sp readable prompt text + staggered 35ms cascade (offsetY 12dp + blur 4dp + fade).
 */
@Composable
internal fun DshHeroSuggestionsList(
    items: List<ChatStarterPrompt>,
    hotBadgeLabel: String = "热门",
    compact: Boolean = false,
    visible: Boolean = true,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLight = DswTheme.colors.isLight
    val reduceMotion = DswTheme.glass.reduceMotion
    val density = LocalDensity.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
    ) {
        items.forEachIndexed { idx, item ->
            var rowShown by remember(item.id) { mutableStateOf(visible) }
            androidx.compose.runtime.LaunchedEffect(visible, item.id) {
                if (visible && !reduceMotion && idx > 0) {
                    delay(idx * 35L)
                }
                rowShown = visible
            }
            val progress by animateFloatAsState(
                targetValue = if (rowShown) 1f else 0f,
                animationSpec = if (reduceMotion) tween(160) else spring(dampingRatio = 0.86f, stiffness = 360f),
                label = "starter-cascade-$idx",
            )
            val blurRadius = if (reduceMotion || DswTheme.glass.reduceTransparency) 0.dp else ((1f - progress) * 4f).dp
            val offsetYPx = with(density) { (if (reduceMotion) 0.dp else ((1f - progress) * 12f).dp).toPx() }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = progress.coerceIn(0f, 1f)
                        translationY = offsetYPx
                    }
                    .then(
                        if (blurRadius > 0.25.dp) Modifier.blur(blurRadius, BlurredEdgeTreatment.Unbounded)
                        else Modifier,
                    )
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = visible) { onPick(item.promptText) }
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Icon(
                    imageVector = starterIconForKey(item.iconKey),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = DswTheme.colors.labelPrimary.copy(alpha = 0.84f),
                )
                Text(
                    text = item.title,
                    color = DswTheme.colors.labelPrimary.copy(alpha = 0.88f),
                    fontSize = if (compact) 15.5.sp else 16.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.isHot) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFFF97316).copy(alpha = if (isLight) 0.10f else 0.20f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = hotBadgeLabel,
                            color = Color(0xFFEA580C),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Gemini-style floating mini Liquid Glass segmented mode pill (`聊天 | 任务`, 132dp wide matching iOS)
 * perched serenely right above the floating glass composer capsule.
 */
@Composable
internal fun DshFloatingModePill(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val isLight = DswTheme.colors.isLight
    val pillW = (options.size * 66).dp
    val hasSelection = selectedIndex in options.indices
    val clamped = selectedIndex.coerceIn(0, options.lastIndex)
    val fgBackdrop = resolveGlasmioBackdrop(GlassBackdropScope.FOREGROUND)

    if (DswTheme.glass.isLiquidGlassActive && fgBackdrop != null) {
        val items = remember(options) { options.mapIndexed { idx, label -> idx to label } }
        val selectedKey = selectedIndex.takeIf { it in options.indices }
        GlasmioSegmentedControl(
            items = items,
            selected = selectedKey,
            onSelected = { idx -> if (idx != null) onSelect(idx) },
            modifier = modifier.width(pillW),
            backdrop = fgBackdrop,
            height = 38.dp,
        )
        return
    }

    DswGlassSurface(
        modifier = modifier.width((options.size * 66).dp).height(38.dp),
        tier = GlassTier.PILL,
        cornerRadius = 100.dp,
        backdropScope = GlassBackdropScope.FOREGROUND,
        drawShadow = true,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(3.5.dp)) {
            val segW = maxWidth / options.size
            val animatedIdx by animateFloatAsState(
                targetValue = clamped.toFloat(),
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
                label = "mode-pill-idx",
            )
            // Liquid Glass lens stretch while traveling between tabs (inspired by liquidglass.onemorethink.dev GlassTabs)
            val travelDelta = kotlin.math.abs(animatedIdx - clamped.toFloat()).coerceIn(0f, 1f)
            val stretchX = 1f + travelDelta * 0.14f
            val stretchY = 1f - travelDelta * 0.05f
            val offsetX = segW * animatedIdx

            if (hasSelection) {
                Box(
                    modifier = Modifier
                        .offset(x = offsetX)
                        .width(segW)
                        .fillMaxHeight()
                        .graphicsLayer {
                            scaleX = stretchX
                            scaleY = stretchY
                        }
                        .clip(CircleShape)
                        .background(
                            brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                                colors = if (isLight) {
                                    listOf(
                                        Color.White.copy(alpha = 0.96f),
                                        Color(0xFFF3F7FF).copy(alpha = 0.86f),
                                    )
                                } else {
                                    listOf(
                                        Color.White.copy(alpha = 0.24f),
                                        Color.White.copy(alpha = 0.13f),
                                    )
                                },
                            ),
                        )
                        .border(
                            width = 0.8.dp,
                            brush = androidx.compose.ui.graphics.Brush.linearGradient(
                                colors = if (isLight) {
                                    listOf(
                                        Color.White,
                                        Color(0xFF0F172A).copy(alpha = 0.08f),
                                        Color.White.copy(alpha = 0.92f),
                                    )
                                } else {
                                    listOf(
                                        Color.White.copy(alpha = 0.45f),
                                        Color.White.copy(alpha = 0.10f),
                                        Color.White.copy(alpha = 0.28f),
                                    )
                                },
                            ),
                            shape = CircleShape,
                        ),
                )
            }
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                options.forEachIndexed { idx, label ->
                    val active = hasSelection && idx == clamped
                    val textScale by animateFloatAsState(
                        targetValue = if (active) 1.03f else 0.98f,
                        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
                        label = "mode-pill-text-scale",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onSelect(idx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) DswTheme.colors.labelPrimary else DswTheme.colors.labelSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier.graphicsLayer {
                                scaleX = textScale
                                scaleY = textScale
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * iOS Fig. 7 Floating Translucent Liquid Glass Model Quick-Switcher Menu (`FloatingModelPopover`):
 * - Anchored directly beneath the top-left model header (`width = 284dp`, `cornerRadius = 24dp`)
 * - Shows top 4 selectable models with checkmarks + bare vendor logos
 * - Footer row: "思考等级 · <effort> · 更多厂商与星光滑块 ›" -> opens full Starlight ModelPickerSheet
 * - When unconfigured: compact 1-tap "配置 API Key 与模型服务商" CTA
 */
internal data class QuickModelPopoverItem(
    val id: String,
    val providerId: String,
    val providerName: String,
    val title: String,
    val subtitle: String,
    val brand: Brand?,
    val selected: Boolean,
    val onSelect: () -> Unit,
)

@Composable
internal fun DshFloatingModelPopoverOverlay(
    visible: Boolean,
    items: List<QuickModelPopoverItem>,
    effortLabel: String,
    onDismiss: () -> Unit,
    onOpenFullThinkingSheet: () -> Unit,
    onOpenConfigureApi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val dividerColor = DswTheme.colors.labelPrimary.copy(alpha = if (isLight) 0.08f else 0.12f)

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxSize().zIndex(25f),
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(140)),
    ) {
        Box(Modifier.fillMaxSize()) {
            // Subtle tap-outside backdrop scrim matching iOS ChatView.swift:590
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (isLight) 0.08f else 0.24f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )

            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(180)) + scaleIn(
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f),
                    initialScale = 0.94f,
                    transformOrigin = TransformOrigin(0f, 0f),
                ),
                exit = fadeOut(tween(130)) + scaleOut(
                    animationSpec = tween(130),
                    targetScale = 0.94f,
                    transformOrigin = TransformOrigin(0f, 0f),
                ),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 56.dp, top = 54.dp),
            ) {
                DswGlassSurface(
                    modifier = Modifier.width(284.dp),
                    tier = GlassTier.FLOATING,
                    variant = io.github.hakunm.deepseekharness.shared.design.GlassVariant.TINTED,
                    cornerRadius = 24.dp,
                    tintOverride = if (isLight) Color.White.copy(alpha = 0.76f) else Color(0xFF141B29).copy(alpha = 0.78f),
                    backdropScope = GlassBackdropScope.FOREGROUND,
                    drawShadow = true,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (items.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    SfIcon("key", null, size = 14.dp, tint = Color(0xFFF59E0B))
                                    Text(
                                        "尚未配置可用模型",
                                        color = DswTheme.colors.labelPrimary,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Text(
                                    "请先配置 API Key 并拉取模型列表",
                                    color = DswTheme.colors.labelSecondary,
                                    fontSize = 12.sp,
                                )
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                                thickness = 0.6.dp,
                                color = dividerColor,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onDismiss()
                                        onOpenConfigureApi()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                SfIcon("key", null, size = 14.dp, tint = accent)
                                Text(
                                    "配置 API Key 与模型服务商",
                                    color = accent,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                SfIcon("chevron.right", null, size = 11.dp, tint = DswTheme.colors.labelSecondary)
                            }
                        } else {
                            items.take(4).forEach { entry ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            entry.onSelect()
                                            onDismiss()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) {
                                        if (entry.selected) {
                                            SfIcon("checkmark", null, size = 13.dp, tint = DswTheme.colors.labelPrimary)
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            ModelBrandBadge(brand = entry.brand, size = 15.dp)
                                            Text(
                                                entry.title,
                                                color = DswTheme.colors.labelPrimary,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            entry.subtitle,
                                            color = DswTheme.colors.labelSecondary,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                                thickness = 0.6.dp,
                                color = dividerColor,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onDismiss()
                                        onOpenFullThinkingSheet()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Spacer(Modifier.width(16.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        "思考等级",
                                        color = DswTheme.colors.labelPrimary,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        "$effortLabel · 更多厂商与星光滑块",
                                        color = DswTheme.colors.labelSecondary,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                SfIcon("chevron.right", null, size = 12.dp, tint = DswTheme.colors.labelSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Apple iOS 26 / Gemini Floating Liquid Glass `+` Action Sheet:
 * - Floating 4-rounded-corner (`28dp`) frosted glass sheet with live blurred backdrop
 * - Top Row: Horizontal large 108×106dp `cornerRadius(24)` squircle tiles (`照片 / 相机 / 文件 / 工作区`)
 * - Context-adaptive borderless vertical menu rows (Chat tools vs Task execution + Labs Auto-Execute switch!)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DshPlusActionSheet(
    onDismiss: () -> Unit,
    localActive: Boolean,
    workspaceLabel: String,
    modelSummary: String,
    themeSummary: String,
    permissionSummary: String,
    onPickImage: () -> Unit,
    onTakePhoto: (() -> Unit)? = null,
    onPickWorkspace: () -> Unit,
    onPickFile: () -> Unit,
    onOpenWorkbench: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onOpenThemePicker: () -> Unit,
    onOpenPermission: () -> Unit,
    onNewChat: (() -> Unit)? = null,
    isTaskMode: Boolean = false,
    autoExecuteEnabled: Boolean = false,
    onToggleAutoExecute: ((Boolean) -> Unit)? = null,
    onOpenAutomation: (() -> Unit)? = null,
    onQuickPrompt: ((String) -> Unit)? = null,
    phoneControlActive: Boolean = false,
    phoneControlReady: Boolean = false,
    phoneControlSummary: String? = null,
    onTogglePhoneControl: (() -> Unit)? = null,
    onOpenPhoneControlSetup: (() -> Unit)? = null,
    statsRow: (@Composable () -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isLight = DswTheme.colors.isLight
    val tileBg = if (isLight) Color(0xFF0F172A).copy(alpha = 0.055f) else Color.White.copy(alpha = 0.11f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.34f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SquircleActionTile(
                        sfSymbol = "photo.on.rectangle",
                        label = "照片",
                        enabled = localActive,
                        tileBg = tileBg,
                        onClick = { onDismiss(); onPickImage() },
                        modifier = Modifier.width(96.dp),
                    )
                    if (onTakePhoto != null) {
                        SquircleActionTile(
                            sfSymbol = "camera",
                            label = "相机",
                            enabled = localActive,
                            tileBg = tileBg,
                            onClick = { onDismiss(); onTakePhoto() },
                            modifier = Modifier.width(96.dp),
                        )
                    }
                    SquircleActionTile(
                        sfSymbol = "doc",
                        icon = Icons.Outlined.Description,
                        label = "文件",
                        enabled = localActive,
                        tileBg = tileBg,
                        onClick = { onDismiss(); onPickFile() },
                        modifier = Modifier.width(96.dp),
                    )
                    SquircleActionTile(
                        sfSymbol = "folder",
                        label = workspaceLabel,
                        enabled = true,
                        tileBg = tileBg,
                        onClick = { onDismiss(); onPickWorkspace() },
                        modifier = Modifier.width(96.dp),
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (onQuickPrompt != null && localActive) {
                        if (!isTaskMode) {
                            PlusSheetRow(
                                sfSymbol = "photo.on.rectangle",
                                title = "生成图片",
                                subtitle = "做图与修图",
                                onClick = { onDismiss(); onQuickPrompt("帮我生成一张图片：") },
                            )
                            PlusSheetRow(
                                sfSymbol = "video",
                                icon = Icons.Outlined.Slideshow,
                                title = "生成视频",
                                subtitle = "让奇思妙想成为现实",
                                onClick = { onDismiss(); onQuickPrompt("帮我生成一段视频：") },
                            )
                            PlusSheetRow(
                                sfSymbol = "music.note",
                                title = "创作音乐",
                                subtitle = "制作音轨",
                                onClick = { onDismiss(); onQuickPrompt("帮我创作一段音乐：") },
                            )
                            PlusSheetRow(
                                sfSymbol = "globe",
                                title = "Canvas",
                                subtitle = "编写代码、撰写内容或制作网页",
                                onClick = { onDismiss(); onQuickPrompt("@Canvas ") },
                            )
                            PlusSheetRow(
                                sfSymbol = "magnifyingglass",
                                title = "Deep Research",
                                subtitle = "获取详细报告或附近地点",
                                onClick = { onDismiss(); onQuickPrompt("@Deep Research ") },
                            )
                        } else {
                            PlusSheetRow(
                                sfSymbol = "folder",
                                title = "绑定任务文件夹",
                                subtitle = "$workspaceLabel · $permissionSummary",
                                onClick = { onDismiss(); onPickWorkspace() },
                            )
                            if (onToggleAutoExecute != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    SfIcon("lock", null, size = 20.dp, tint = DswTheme.colors.labelPrimary)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                "工作区自动执行",
                                                color = DswTheme.colors.labelPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(
                                                        DswTheme.colors.labelPrimary.copy(alpha = if (isLight) 0.08f else 0.14f),
                                                    )
                                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    "Labs",
                                                    color = DswTheme.colors.labelSecondary,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                        Text(
                                            "工作区内文件与网络自动执行",
                                            color = DswTheme.colors.labelSecondary,
                                            fontSize = 12.sp,
                                        )
                                    }
                                    io.github.hakunm.deepseekharness.ui.glass.DshSwitch(
                                        checked = autoExecuteEnabled,
                                        onCheckedChange = onToggleAutoExecute,
                                    )
                                }
                            }
                            if (onOpenAutomation != null) {
                                PlusSheetRow(
                                    sfSymbol = "clock",
                                    title = "自动化任务",
                                    subtitle = "管理定时任务与手机系统能力",
                                    onClick = { onDismiss(); onOpenAutomation() },
                                )
                            }
                        }
                    }
                    if (onNewChat != null) {
                        PlusSheetRow(
                            sfSymbol = "square.and.pencil",
                            title = "新建对话",
                            subtitle = "开启一段全新会话（保留当前历史）",
                            onClick = { onDismiss(); onNewChat() },
                        )
                    }
                    if (onTogglePhoneControl != null && onOpenPhoneControlSetup != null) {
                        PlusPhoneControlRow(
                            active = phoneControlActive,
                            ready = phoneControlReady,
                            summary = phoneControlSummary ?: if (phoneControlActive) {
                                if (phoneControlReady) "已进入手机控制模式 · 无障碍已就绪" else "已进入手机控制模式 · 需开启无障碍权限"
                            } else {
                                if (phoneControlReady) "无障碍已就绪 · 点击切换为手机控制模式" else "需开启无障碍权限 · 点击前往配置"
                            },
                            onToggle = { onDismiss(); onTogglePhoneControl() },
                            onConfigure = { onDismiss(); onOpenPhoneControlSetup() },
                        )
                    }
                    PlusSheetRow(
                        sfSymbol = "sparkles",
                        title = "思考等级与模型",
                        subtitle = modelSummary,
                        onClick = { onDismiss(); onOpenModelPicker() },
                    )
                    PlusSheetRow(
                        sfSymbol = "paintpalette",
                        title = "主题与液态玻璃",
                        subtitle = "$themeSummary · 多套光学主题与插件 v2",
                        onClick = { onDismiss(); onOpenThemePicker() },
                    )
                    PlusSheetRow(
                        sfSymbol = "slider.horizontal.3",
                        title = "打开工作台",
                        subtitle = "终端、实时时间线、分享快照与 DeepSeek 导入",
                        onClick = { onDismiss(); onOpenWorkbench() },
                    )
                }

                statsRow?.let {
                    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp)) { it() }
                }
            }
        }
    }
}

@Composable
private fun SquircleActionTile(
    sfSymbol: String,
    label: String,
    enabled: Boolean,
    tileBg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val isLight = DswTheme.colors.isLight
    val shape = remember { ContinuousRoundedRectangle(24.dp) }
    val tint = if (enabled) DswTheme.colors.labelPrimary.copy(alpha = 0.92f) else DswTheme.colors.labelCaption
    Box(
        modifier = modifier
            .height(96.dp)
            .clip(shape)
            .background(tileBg)
            .border(0.6.dp, Color.White.copy(alpha = if (isLight) 0.55f else 0.10f), shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = tint)
            } else {
                SfIcon(
                    systemName = sfSymbol,
                    contentDescription = null,
                    size = 22.dp,
                    tint = tint,
                )
            }
            Text(
                text = label,
                color = if (enabled) DswTheme.colors.labelPrimary else DswTheme.colors.labelCaption,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlusSheetRow(
    sfSymbol: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedRectangle(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = DswTheme.colors.labelPrimary)
        } else {
            SfIcon(
                systemName = sfSymbol,
                contentDescription = null,
                size = 20.dp,
                tint = DswTheme.colors.labelPrimary,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = DswTheme.colors.labelPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = DswTheme.colors.labelSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlusPhoneControlRow(
    active: Boolean,
    ready: Boolean,
    summary: String,
    onToggle: () -> Unit,
    onConfigure: () -> Unit,
) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val okGreen = Color(0xFF22C55E)
    val tint = when {
        active && ready -> okGreen
        active -> accent
        else -> DswTheme.colors.labelPrimary
    }
    val rowBg = if (active) {
        accent.copy(alpha = if (isLight) 0.10f else 0.18f)
    } else {
        Color.Transparent
    }
    val badgeBg = when {
        active && ready -> okGreen.copy(alpha = 0.16f)
        active -> accent.copy(alpha = 0.16f)
        ready -> okGreen.copy(alpha = 0.12f)
        else -> if (isLight) Color(0xFF0F172A).copy(alpha = 0.06f) else Color.White.copy(alpha = 0.10f)
    }
    val badgeText = when {
        active && ready -> "已开启"
        active -> "待授权"
        ready -> "已就绪"
        else -> "未开启"
    }
    val badgeColor = when {
        active && ready -> okGreen
        active -> accent
        ready -> okGreen
        else -> DswTheme.colors.labelSecondary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedRectangle(16.dp))
            .background(rowBg)
            .clickable(onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = if (active) Icons.Outlined.PhoneAndroid else Icons.Outlined.TouchApp,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = tint,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "手机控制",
                    color = DswTheme.colors.labelPrimary,
                    fontSize = 15.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 7.dp, vertical = 1.5.dp),
                ) {
                    Text(
                        text = badgeText,
                        color = badgeColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = summary,
                color = DswTheme.colors.labelSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(
                    if (isLight) Color(0xFF0F172A).copy(alpha = 0.06f) else Color.White.copy(alpha = 0.10f),
                )
                .clickable(onClick = onConfigure)
                .padding(horizontal = 11.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "配置",
                color = DswTheme.colors.labelPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
