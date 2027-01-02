package io.github.hakunm.deepseekharness.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.widget.Toast
import io.github.hakunm.deepseekharness.local.LocationPrivacyLevel
import io.github.hakunm.deepseekharness.local.NativeCapabilitySettings
import io.github.hakunm.deepseekharness.local.NativeCapabilitySettingsStore
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ScreenShare
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.agent.AccessibilityPhoneBackend
import io.github.hakunm.deepseekharness.agent.PhoneAgentEngine
import io.github.hakunm.deepseekharness.agent.PhoneAgentProtocol
import io.github.hakunm.deepseekharness.agent.PhoneControlService
import io.github.hakunm.deepseekharness.agent.PhoneOverlaySettings
import io.github.hakunm.deepseekharness.agent.ScreenCaptureService
import io.github.hakunm.deepseekharness.local.PhonePermissionPolicy
import io.github.hakunm.deepseekharness.local.PhoneScreen
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 「设置 / 任务模式 → 手机控制」：
 * 对标 ccch1mneyyy/dsh-go P0 体验：
 * 1) 侧载「受限制设置」品牌引导 + 本地结构化「试读当前屏幕」
 * 2) Android 11+ 免录屏弹窗原生无感截屏（低版本自动回退 MediaProjection）
 * 3) 三态交互式液态玻璃悬浮控制岛 + 自动点弹窗 + 完成后自动返回 + 熄屏保护
 * 4) 免无障碍系统快捷动作（定闹钟 / 倒计时 / 日程 / 地图导航 / 分享）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneControlSection(
    modifier: Modifier = Modifier,
    onServiceStatusChanged: () -> Unit = {},
    visualAllowed: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val overlaySettings = remember { PhoneOverlaySettings(context) }

    var overlayEnabled by remember { mutableStateOf(overlaySettings.enabled) }
    var overlayOpacity by remember { mutableStateOf(overlaySettings.opacity) }
    var edgeEnabled by remember { mutableStateOf(overlaySettings.edgeEnabled) }
    var lowMotion by remember { mutableStateOf(overlaySettings.lowMotion) }
    var autoDismissEnabled by remember { mutableStateOf(overlaySettings.autoDismissEnabled) }
    var autoReturnEnabled by remember { mutableStateOf(overlaySettings.autoReturnEnabled) }
    var autoCollapseEnabled by remember { mutableStateOf(overlaySettings.autoCollapseEnabled) }

    val previewBusyMessage = stringResource(R.string.phone_overlay_preview_busy)
    val previewMessage = stringResource(R.string.phone_overlay_preview_running)
    val screenCaptureDeniedMessage = stringResource(R.string.screen_capture_denied)
    val accessibilityNotEnabledMessage = stringResource(R.string.accessibility_not_enabled)
    val unknownCommandMessage = stringResource(R.string.phone_unknown_command)

    var accessibilityOn by remember { mutableStateOf(PhoneControlService.isEnabled(context)) }
    var serviceConnected by remember { mutableStateOf(PhoneControlService.isConnected()) }
    var awaitingA11yReturn by remember { mutableStateOf(false) }
    var a11yStillOffAfterReturn by remember { mutableStateOf(false) }
    var showRestrictedGuide by remember { mutableStateOf(false) }
    var screenPreviewSnapshot by remember { mutableStateOf<PhoneScreen?>(null) }

    val captureState by ScreenCaptureService.state.collectAsState()
    val capturing = captureState.active
    val nativeScreenshotSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    val visualReady = capturing || (nativeScreenshotSupported && serviceConnected)
    val currentVisualAllowed by rememberUpdatedState(visualAllowed)
    val currentStatusChanged by rememberUpdatedState(onServiceStatusChanged)
    var command by remember { mutableStateOf("") }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var screenshotSize by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val connected by PhoneControlService.connected.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        fun refresh() {
            val enabledNow = PhoneControlService.isEnabled(context)
            accessibilityOn = enabledNow
            serviceConnected = PhoneControlService.isConnected()
            if (awaitingA11yReturn) {
                awaitingA11yReturn = false
                a11yStillOffAfterReturn = !enabledNow
            } else if (enabledNow) {
                a11yStillOffAfterReturn = false
            }
            currentStatusChanged()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        refresh()
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(connected, captureState) {
        serviceConnected = connected
        if (!captureState.active) screenshotSize = null
        currentStatusChanged()
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null && currentVisualAllowed) {
            runCatching { ScreenCaptureService.start(context, result.resultCode, data) }
                .onFailure { status = screenCaptureDeniedMessage }
            onServiceStatusChanged()
        } else {
            status = screenCaptureDeniedMessage
        }
    }

    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val dividerColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.09f)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NativeCapabilitySection()

        // 1. Accessibility Service + Side-load Guide + Test Screen Read Glass Card
        GlassInnerSectionCard(
            icon = Icons.Outlined.Accessibility,
            title = "无障碍控制服务",
            statusText = when {
                accessibilityOn && serviceConnected -> "已连接就绪"
                accessibilityOn -> "连接中…"
                else -> stringResource(R.string.accessibility_not_enabled)
            },
            statusOk = accessibilityOn && serviceConnected,
        ) {
            Text(
                "读取屏幕控件并模拟点击/滑动/输入，密码、验证码与支付场景默认强制拦截脱敏，熄屏自动中止任务。",
                color = DswTheme.colors.labelSecondary,
                style = MaterialTheme.typography.bodySmall,
                lineHeight = 18.sp,
            )
            if (accessibilityOn && !serviceConnected) {
                Text(
                    stringResource(R.string.phone_service_connecting),
                    color = DswTheme.colors.accent,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (a11yStillOffAfterReturn && !accessibilityOn) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFF59E0B).copy(alpha = 0.13f))
                        .border(0.75.dp, Color(0xFFF59E0B).copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .clickable { showRestrictedGuide = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, Modifier.size(18.dp), tint = Color(0xFFD97706))
                    Text(
                        "无障碍开关灰色点不动？点击查看 Android「受限制设置」解除指南",
                        color = DswTheme.colors.labelPrimary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DswGlassButton(
                    onClick = {
                        awaitingA11yReturn = true
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                    variant = if (accessibilityOn) GlassVariant.CLEAR else GlassVariant.TINTED,
                    modifier = Modifier.weight(1f).height(44.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Outlined.Accessibility, null, Modifier.size(17.dp))
                    Text(
                        if (accessibilityOn) "无障碍设置" else "去开启无障碍",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                DswGlassButton(
                    onClick = {
                        scope.launch {
                            val control = awaitControlService()
                            if (control == null) {
                                status = accessibilityNotEnabledMessage
                            } else {
                                val backend = AccessibilityPhoneBackend(context)
                                val observed = backend.observe()?.let(PhonePermissionPolicy::redact)
                                if (observed != null) {
                                    screenPreviewSnapshot = observed
                                    status = "试读成功：${observed.packageName} · ${observed.nodes.size} 个控件"
                                } else {
                                    status = "暂时无法读取当前窗口"
                                }
                                onServiceStatusChanged()
                            }
                        }
                    },
                    enabled = accessibilityOn,
                    modifier = Modifier.height(44.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Icon(Icons.Outlined.Visibility, null, Modifier.size(16.dp))
                    Text("试读屏幕", fontSize = 13.sp)
                }
            }
            if (!accessibilityOn) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showRestrictedGuide = true }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, Modifier.size(15.dp), tint = accent)
                    Text(
                        "无障碍开关点不动？查看侧载解除限制步骤",
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // 2. Zero-Prompt Native Visual Screenshot (API 30+) / Legacy MediaProjection Card
        GlassInnerSectionCard(
            icon = Icons.AutoMirrored.Outlined.ScreenShare,
            title = if (nativeScreenshotSupported) "无感视觉截屏（免录屏弹窗）" else stringResource(R.string.visual_title),
            statusText = when {
                nativeScreenshotSupported && serviceConnected -> "原生无感已就绪"
                capturing -> stringResource(R.string.visual_os_active)
                nativeScreenshotSupported -> "待开启无障碍"
                else -> stringResource(R.string.visual_os_inactive)
            },
            statusOk = visualReady,
        ) {
            if (nativeScreenshotSupported) {
                Text(
                    "当前系统支持 Android 11+ 无障碍原生截屏：开启无障碍后即可按需自动截取安全画面辅助视觉定位，无需再反复弹出系统「开始录制或投射」授权框。",
                    color = DswTheme.colors.labelSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 18.sp,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassStatusChip(
                        text = if (serviceConnected) "零弹窗通道已激活" else "连接无障碍后自动生效",
                        ok = serviceConnected,
                    )
                    if (capturing) {
                        GlassStatusChip(text = "录屏通道同时运行", ok = true)
                    }
                }
            } else {
                Text(
                    stringResource(R.string.visual_help),
                    color = DswTheme.colors.labelSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 18.sp,
                )
                GlassStatusChip(
                    text = stringResource(if (visualAllowed) R.string.visual_phone_consent_on else R.string.visual_need_phone_consent),
                    ok = visualAllowed,
                )
            }
            screenshotSize?.let { (w, h) ->
                Text(
                    stringResource(R.string.screen_capture_size, w, h),
                    color = DswTheme.colors.labelTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!nativeScreenshotSupported || capturing) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!nativeScreenshotSupported) {
                        DswGlassButton(
                            onClick = {
                                if (!visualAllowed || capturing) return@DswGlassButton
                                val manager = context.getSystemService(MediaProjectionManager::class.java)
                                if (manager == null) {
                                    status = screenCaptureDeniedMessage
                                } else {
                                    projectionLauncher.launch(manager.createScreenCaptureIntent())
                                }
                            },
                            enabled = visualAllowed && serviceConnected && !capturing && !captureState.starting,
                            variant = GlassVariant.TINTED,
                            modifier = Modifier.weight(1f).height(44.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.ScreenShare, null, Modifier.size(17.dp))
                            Text(
                                stringResource(if (captureState.reason == "needs_authorization") R.string.visual_enable_action else R.string.visual_reauthorize),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    if (capturing) {
                        DswGlassButton(
                            onClick = {
                                ScreenCaptureService.stop(context)
                                screenshotSize = null
                            },
                            modifier = Modifier.height(44.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            Text(stringResource(R.string.stop_screen_capture), fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // 3. 3-State Floating Control Island + Smart Automation Glass Card
        GlassInnerSectionCard(
            icon = Icons.Outlined.Layers,
            title = "三态悬浮控制岛与智能行为",
            statusText = if (overlayEnabled) "胶囊 · 卡片 · 小球" else "已关闭",
            statusOk = overlayEnabled,
        ) {
            GlassToggleRow(
                label = "启用三态悬浮控制岛",
                subtitle = "支持暂停/继续、长按急停、展开看步骤与中途插话改方向",
                checked = overlayEnabled,
                onCheckedChange = { overlayEnabled = it; overlaySettings.enable(it) },
            )
            HorizontalDivider(color = dividerColor)
            GlassToggleRow(
                label = "自动点掉干扰弹窗",
                subtitle = "遇到开屏「跳过」「以后再说」「我知道了」自动关闭，省时省 Token",
                checked = autoDismissEnabled,
                onCheckedChange = { autoDismissEnabled = it; overlaySettings.autoDismissEnable(it) },
            )
            HorizontalDivider(color = dividerColor)
            GlassToggleRow(
                label = "完成后自动返回 DSHarness Go",
                subtitle = "手机任务结束时自动切回当前对话查看执行结果",
                checked = autoReturnEnabled,
                onCheckedChange = { autoReturnEnabled = it; overlaySettings.autoReturnEnable(it) },
            )
            HorizontalDivider(color = dividerColor)
            GlassToggleRow(
                label = "闲置时自动收成小球",
                subtitle = "展开卡片或胶囊无操作几秒后自动贴边折叠",
                checked = autoCollapseEnabled,
                onCheckedChange = { autoCollapseEnabled = it; overlaySettings.autoCollapseEnable(it) },
            )
            HorizontalDivider(color = dividerColor)
            GlassToggleRow(
                label = stringResource(R.string.phone_overlay_edge),
                checked = edgeEnabled,
                onCheckedChange = { edgeEnabled = it; overlaySettings.edgeEnable(it) },
            )
            HorizontalDivider(color = dividerColor)
            GlassToggleRow(
                label = stringResource(R.string.phone_overlay_low_motion),
                checked = lowMotion,
                onCheckedChange = { lowMotion = it; overlaySettings.lowMotion(it) },
            )
            HorizontalDivider(color = dividerColor)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "控制岛不透明度",
                        style = MaterialTheme.typography.bodySmall,
                        color = DswTheme.colors.labelSecondary,
                    )
                    Text(
                        "${(overlayOpacity * 100).toInt()}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                }
                GlassOpacitySlider(
                    value = overlayOpacity,
                    onValueChange = { overlayOpacity = it; overlaySettings.opacity(it) },
                    activeColor = accent,
                    trackColor = dividerColor,
                )
            }
            DswGlassButton(
                onClick = {
                    status = if (PhoneControlService.getInstance()?.previewStatus() == true) previewMessage else previewBusyMessage
                },
                enabled = (overlayEnabled || edgeEnabled) && serviceConnected,
                variant = GlassVariant.TINTED,
                modifier = Modifier.fillMaxWidth().height(42.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                Text("预览三态悬浮控制岛", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        // 4. Accessibility-Free System Actions Card
        GlassInnerSectionCard(
            icon = Icons.Outlined.AutoAwesome,
            title = "免无障碍系统直达动作",
            statusText = "随时可用",
            statusOk = true,
        ) {
            Text(
                "即使未开启无障碍服务，在对话中直接说以下指令也会通过系统原生 Intent 直接拉起对应界面：",
                color = DswTheme.colors.labelSecondary,
                style = MaterialTheme.typography.bodySmall,
                lineHeight = 18.sp,
            )
            val chipBg = if (isLight) Color(0xFF0F172A).copy(alpha = 0.055f) else Color.White.copy(alpha = 0.08f)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("定闹钟", "设倒计时", "新建日程", "地图导航", "系统分享").forEach { item ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(chipBg)
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    ) {
                        Text(item, fontSize = 12.sp, color = DswTheme.colors.labelPrimary, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // 5. Collapsible Diagnostics Glass Card
        val diagShape = RoundedCornerShape(20.dp)
        val diagBg = if (isLight) Color.White.copy(alpha = 0.66f) else Color.White.copy(alpha = 0.06f)
        val diagBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.10f)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(diagShape)
                .background(diagBg)
                .border(0.75.dp, diagBorder, diagShape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { advancedExpanded = !advancedExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Terminal, null, Modifier.size(17.dp), tint = DswTheme.colors.labelSecondary)
                Text(
                    stringResource(if (advancedExpanded) R.string.settings_hide_diagnostics else R.string.settings_advanced_diagnostics),
                    style = MaterialTheme.typography.labelLarge,
                    color = DswTheme.colors.labelPrimary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = DswTheme.colors.labelSecondary,
                )
            }
            if (advancedExpanded) {
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.phone_command_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
                DswGlassButton(
                    onClick = {
                        val action = PhoneAgentProtocol.parseCommand(command)
                        when {
                            !accessibilityOn -> status = accessibilityNotEnabledMessage
                            action == null -> status = unknownCommandMessage
                            else -> scope.launch {
                                val control = awaitControlService()
                                status = if (control == null) {
                                    accessibilityNotEnabledMessage
                                } else {
                                    val engine = PhoneAgentEngine(control, ScreenCaptureService.getInstance())
                                    when (val result = engine.executeAction(action)) {
                                        is PhoneAgentEngine.ExecutionResult.Success -> result.message
                                        is PhoneAgentEngine.ExecutionResult.Failed -> result.reason
                                    }
                                }
                                onServiceStatusChanged()
                            }
                        }
                    },
                    enabled = accessibilityOn && command.isNotBlank(),
                    variant = GlassVariant.TINTED,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(17.dp))
                    Text(stringResource(R.string.phone_command_run), fontSize = 13.sp)
                }
            }
            status?.let {
                Text(
                    stringResource(R.string.phone_command_result, it),
                    color = DswTheme.colors.labelSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    // Restricted Settings Guide Bottom Sheet (Android 13-15 side-load fix!)
    if (showRestrictedGuide) {
        RestrictedSettingsGuideSheet(onDismiss = { showRestrictedGuide = false })
    }

    // Structured Local Screen-Read Preview Sheet
    screenPreviewSnapshot?.let { snapshot ->
        ScreenPreviewSheet(
            screen = snapshot,
            onDismiss = { screenPreviewSnapshot = null },
        )
    }
}

/**
 * First-time privacy & safety disclosure bottom sheet before enabling phone control.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneControlDisclosureSheet(
    onAgree: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val cardBg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.065f)
    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.11f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.42f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(top = 6.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Security, null, Modifier.size(20.dp), tint = accent)
                        Text("手机控制说明与隐私边界", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = DswTheme.colors.labelPrimary)
                    }
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Close, "关闭", Modifier.size(17.dp))
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    DisclosureBullet("读取范围", "仅在你发起手机任务时读取当前界面文字结构（以及必要时的安全截屏）发送给你配置的模型。")
                    DisclosureBullet("硬安全拦截", "密码框、验证码、邮箱手机号自动脱敏；支付、转账、扣款与录屏授权弹窗强制拦截，始终交由你手动完成。")
                    DisclosureBullet("随时接管", "执行期间屏幕顶部常驻悬浮控制岛，随时点按暂停、长按 1 秒急停或展开插话；熄屏自动中止当前操控。")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(46.dp),
                    ) { Text("暂不开启", fontSize = 14.sp) }
                    DswGlassButton(
                        onClick = onAgree,
                        variant = GlassVariant.TINTED,
                        modifier = Modifier.weight(1.3f).height(46.dp),
                    ) { Text("同意并开启", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable
private fun DisclosureBullet(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = DswTheme.colors.labelPrimary)
        Text(body, fontSize = 12.5.sp, lineHeight = 18.sp, color = DswTheme.colors.labelSecondary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestrictedSettingsGuideSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val cardBg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.065f)
    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.11f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.42f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(top = 6.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("无障碍开关灰色点不动？", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = DswTheme.colors.labelPrimary)
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Close, "关闭", Modifier.size(17.dp))
                    }
                }
                Text(
                    "Android 13 及以上系统会默认限制非应用商店安装（侧载）App 开启无障碍服务，只需 3 步解除：",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = DswTheme.colors.labelSecondary,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DisclosureBullet("1. 打开本应用信息页", "点击下方按钮进入「DSHarness Go 应用信息」。")
                    DisclosureBullet("2. 允许受限制的设置", "原生 / 三星 / OPPO / vivo：点右上角「⋮」→「允许受限制的设置」；小米 HyperOS：往下滑动找到「允许受限制的设置」开关并验证指纹/密码。")
                    DisclosureBullet("3. 返回开启无障碍", "重新进入「系统无障碍 → 已下载的应用 → DSHarness Go」即可正常打开开关。")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DswGlassButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}"),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        variant = GlassVariant.TINTED,
                        modifier = Modifier.weight(1f).height(46.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(16.dp))
                        Text("打开应用信息页", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScreenPreviewSheet(
    screen: PhoneScreen,
    onDismiss: () -> Unit,
) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val cardBg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.065f)
    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.11f)
    val readableNodes = remember(screen) {
        screen.nodes.filter { it.label.isNotBlank() || it.clickable || it.editable }.take(40)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.42f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(top = 6.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("当前屏幕读屏结果", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = DswTheme.colors.labelPrimary)
                        Text(
                            "${screen.packageName} · 共 ${screen.nodes.size} 个节点（本地试读，不会发给模型）",
                            fontSize = 11.5.sp,
                            color = DswTheme.colors.labelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Close, "关闭", Modifier.size(17.dp))
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (readableNodes.isEmpty()) {
                        Text("未检测到可读文本控件。", color = DswTheme.colors.labelSecondary, fontSize = 13.sp)
                    } else {
                        readableNodes.forEach { node ->
                            val tag = when {
                                node.sensitive -> "已脱敏"
                                node.editable -> "输入框"
                                node.clickable -> "可点击"
                                else -> "文本"
                            }
                            val tagColor = when {
                                node.sensitive -> Color(0xFFF59E0B)
                                node.editable -> Color(0xFF10B981)
                                node.clickable -> accent
                                else -> DswTheme.colors.labelTertiary
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(tagColor.copy(alpha = 0.14f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(tag, color = tagColor, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                                }
                                Text(
                                    text = node.label.ifBlank { node.className.substringAfterLast('.') },
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassInnerSectionCard(
    icon: ImageVector,
    title: String,
    statusText: String? = null,
    statusOk: Boolean = false,
    content: @Composable () -> Unit,
) {
    val isLight = DswTheme.colors.isLight
    val shape = RoundedCornerShape(20.dp)
    val bg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.06f)
    val border = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.10f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(0.75.dp, border, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = DswTheme.colors.accent)
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = DswTheme.colors.labelPrimary,
                modifier = Modifier.weight(1f),
            )
            if (!statusText.isNullOrBlank()) {
                GlassStatusChip(text = statusText, ok = statusOk)
            }
        }
        content()
    }
}

@Composable
internal fun GlassStatusChip(text: String, ok: Boolean) {
    val color = if (ok) Color(0xFF22C55E) else Color(0xFFF59E0B)
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(0.6.dp, color.copy(alpha = 0.30f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun GlassToggleRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                color = DswTheme.colors.labelPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = DswTheme.colors.labelSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        io.github.hakunm.deepseekharness.ui.glass.DshSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

/**
 * 无障碍服务可能刚好在被系统重新绑定，短暂等待一下再执行命令，
 * 避免用户在服务重启的瞬间点按钮就报「未启用」。
 */
private suspend fun awaitControlService(timeoutMs: Long = 4000): PhoneControlService? {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        PhoneControlService.getInstance()?.let { return it }
        delay(200)
    }
    return PhoneControlService.getInstance()
}

@Composable
private fun GlassOpacitySlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    activeColor: Color,
    trackColor: Color,
    minVal: Float = 0.35f,
    maxVal: Float = 1.0f,
) {
    val fraction = ((value - minVal) / (maxVal - minVal)).coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(minVal, maxVal) {
                detectTapGestures { pos ->
                    if (size.width > 0) {
                        val f = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onValueChange(minVal + f * (maxVal - minVal))
                    }
                }
            }
            .pointerInput(minVal, maxVal) {
                detectDragGestures { change, _ ->
                    change.consume()
                    if (size.width > 0) {
                        val f = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onValueChange(minVal + f * (maxVal - minVal))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(22.dp)) {
            val trackH = 5.dp.toPx()
            val cy = size.height / 2f
            val r = trackH / 2f
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(0f, cy - r),
                size = Size(size.width, trackH),
                cornerRadius = CornerRadius(r, r),
            )
            val thumbR = 9.dp.toPx()
            val activeW = (size.width * fraction).coerceIn(0f, size.width)
            if (activeW > 0f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, cy - r),
                    size = Size(activeW, trackH),
                    cornerRadius = CornerRadius(r, r),
                )
            }
            val cx = activeW.coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
            drawCircle(color = activeColor.copy(alpha = 0.24f), radius = thumbR + 3.dp.toPx(), center = Offset(cx, cy))
            drawCircle(color = Color.White, radius = thumbR, center = Offset(cx, cy))
            drawCircle(color = activeColor.copy(alpha = 0.22f), radius = thumbR, center = Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        }
    }
}

@Composable
private fun NativeCapabilitySection() {
    val context = LocalContext.current
    val store = remember(context) { NativeCapabilitySettingsStore(context) }
    var settings by remember { mutableStateOf(store.load()) }
    fun save(next: NativeCapabilitySettings) {
        settings = next
        store.save(next)
    }
    val owner = LocalLifecycleOwner.current
    var revision by remember { mutableStateOf(0) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { revision++ }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                settings = store.load()
                revision++
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    GlassInnerSectionCard(Icons.Outlined.Security, "手机能力") {
        GlassToggleRow("位置与天气", checked = settings.locationAndWeather) { save(settings.copy(locationAndWeather = it)) }
        LocationPrivacyLevel.entries.forEach { level ->
            val label = when (level) {
                LocationPrivacyLevel.OFF -> "关闭"
                LocationPrivacyLevel.CITY -> "仅城市区级"
                LocationPrivacyLevel.PRECISE -> "精确街道坐标"
            }
            Row(Modifier.fillMaxWidth().clickable(enabled = settings.locationAndWeather) {
                save(settings.copy(locationPrivacy = level))
            }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(selected = settings.effectiveLocationPrivacy == level,
                    onClick = null, enabled = settings.locationAndWeather)
                Text(label, Modifier.padding(start = 12.dp), color = DswTheme.colors.labelPrimary)
            }
        }
        GlassToggleRow("设备状态", checked = settings.deviceStatus) { save(settings.copy(deviceStatus = it)) }
        GlassToggleRow("日历与提醒", checked = settings.calendarAndReminders) { save(settings.copy(calendarAndReminders = it)) }
        GlassToggleRow("系统操作", "闹钟、计时器、导航与分享", settings.systemActions) { save(settings.copy(systemActions = it)) }
        GlassToggleRow("通讯录", checked = settings.contacts) { save(settings.copy(contacts = it)) }
        GlassToggleRow("剪贴板", checked = settings.clipboard) { save(settings.copy(clipboard = it)) }
        Text("Health Connect 健康数据 · 下版本审核后开放", color = DswTheme.colors.labelTertiary, fontSize = 13.sp)
        HorizontalDivider()
        Text("系统权限", color = DswTheme.colors.labelPrimary, fontWeight = FontWeight.Medium)
        val permissions = listOf(
            "定位" to Manifest.permission.ACCESS_COARSE_LOCATION,
            "日历" to Manifest.permission.READ_CALENDAR,
            "通讯录" to Manifest.permission.READ_CONTACTS,
            "麦克风" to Manifest.permission.RECORD_AUDIO,
            "通知" to Manifest.permission.POST_NOTIFICATIONS,
        )
        permissions.forEach { (label, permission) ->
            val location = permission == Manifest.permission.ACCESS_COARSE_LOCATION
            val notifications = permission == Manifest.permission.POST_NOTIFICATIONS
            val precise = location && settings.effectiveLocationPrivacy == LocationPrivacyLevel.PRECISE
            val granted = remember(revision, permission) {
                if (notifications) androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
                else context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
            }
            val fine = remember(revision, permission) {
                location && context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            }
            val status = when {
                fine -> "精确"
                granted && location -> "大致"
                granted -> "已授权"
                else -> "未授权"
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), color = DswTheme.colors.labelPrimary)
                GlassStatusChip(status, granted && (!precise || fine))
                androidx.compose.material3.TextButton(onClick = {
                    val current = store.load()
                    val enabled = when (permission) {
                        Manifest.permission.ACCESS_COARSE_LOCATION -> current.allowsDeviceLocation
                        Manifest.permission.READ_CALENDAR -> current.calendarAndReminders
                        Manifest.permission.READ_CONTACTS -> current.contacts
                        else -> true
                    }
                    when {
                        !enabled -> Toast.makeText(context, "请先开启对应手机能力和隐私选项", Toast.LENGTH_SHORT).show()
                        granted && (!precise || fine) || notifications && Build.VERSION.SDK_INT < 33 ->
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                        precise -> request.launch(io.github.hakunm.deepseekharness.local.runtimePermissions(Manifest.permission.ACCESS_FINE_LOCATION))
                        else -> request.launch(arrayOf(permission))
                    }
                }) { Text(if (granted && (!precise || fine)) "管理" else "授权") }
            }
        }
    }
}
