package io.github.hakunm.deepseekharness.ui.voice

import android.Manifest
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import kotlinx.coroutines.CompletableDeferred
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Thunderstorm
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbCloudy
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.ui.LocalModeController
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.hakunm.deepseekharness.voice.AndroidLivePlaceService
import io.github.hakunm.deepseekharness.voice.AndroidLiveVoiceEngine
import io.github.hakunm.deepseekharness.voice.AndroidMapAppKind
import io.github.hakunm.deepseekharness.voice.LiveSourceChip
import io.github.hakunm.deepseekharness.voice.LiveVoicePhase
import io.github.hakunm.deepseekharness.voice.LiveVoiceSettingsStore
import io.github.hakunm.deepseekharness.voice.LiveVoiceTurn
import io.github.hakunm.deepseekharness.voice.LiveWeatherCardSnapshot
import io.github.hakunm.deepseekharness.voice.MapNavigationUriBuilder
import io.github.hakunm.deepseekharness.voice.PlaceCardItem
import io.github.hakunm.deepseekharness.voice.VoiceOrbPalette
import io.github.hakunm.deepseekharness.voice.WeatherIconKind
import io.github.hakunm.deepseekharness.local.LocalToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun describeVoiceApproval(call: LocalToolCall, expanded: Boolean = false): Pair<String, String?> {
    val fallback = call.name to call.arguments
    val args = runCatching { Json.parseToJsonElement(call.arguments) as? JsonObject }.getOrNull() ?: return fallback
    fun value(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    fun summary(vararg parts: String?) = parts.filterNotNull().joinToString(" · ").ifEmpty { null }
    fun preview(key: String = "text") = value(key)?.let { if (!expanded && it.length > 80) it.take(80) + "…" else it }

    return when (call.name) {
        "phone_system_action" -> when (value("action")) {
            "set_alarm" -> {
                val hour = value("hour")?.padStart(2, '0') ?: return fallback
                val minute = value("minute").orEmpty().padStart(2, '0')
                "设置闹钟" to summary("$hour:$minute", value("message"))
            }
            "set_timer" -> {
                val seconds = value("seconds")?.toIntOrNull() ?: return fallback
                val duration = buildList {
                    if (seconds >= 3600) add("${seconds / 3600} 小时")
                    if (seconds / 60 % 60 != 0) add("${seconds / 60 % 60} 分钟")
                    if (seconds % 60 != 0) add("${seconds % 60} 秒")
                }.joinToString(" ")
                "启动计时器" to summary(duration, value("message"))
            }
            "create_calendar_event" -> {
                val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
                fun time(key: String) = value(key)?.toLongOrNull()?.let { format.format(Instant.ofEpochMilli(it)) }
                "创建日程" to summary(value("title"), value("location"),
                    time("beginMillis")?.let { "开始 $it" }, time("endMillis")?.let { "结束 $it" },
                    preview("description")?.let { "备注：$it" })
            }
            "navigate" -> "打开地图导航" to value("destination")?.let { "目的地：$it" }
            "share_text" -> "调用系统分享" to summary(value("subject"), preview())
            else -> fallback
        }
        "get_weather" -> "使用精确位置查询天气" to summary(value("city"), when (val day = value("day")) {
            "today" -> "今天"
            "tomorrow" -> "明天"
            else -> day
        })
        "get_current_location" -> "读取精确街道与坐标" to null
        "search_places" -> "使用精确位置搜索附近地点" to value("query")
        "read_calendar_events" -> {
            val range = value("end_iso")?.let { "至 $it" } ?: "${value("days_ahead") ?: "7"} 天"
            "读取日历日程" to summary(value("start_iso"), range, "最多 20 条")
        }
        "search_contacts" -> "查询联系人姓名与号码" to value("query")?.let { "关键词：$it" }
        "read_clipboard" -> "读取剪贴板文本" to null
        "write_clipboard" -> "替换剪贴板文本" to preview()
        else -> fallback
    }
}

/**
 * Gemini-Parity Adaptive Light/Dark Full-Screen Live Real-Time Voice Experience.
 * - Top floating bar: 2-line menu, Voice Orb + Voice Name · ⚡ Flash Model ⌄ pill, ⋯ settings
 * - ZERO language badges anywhere in the UI (multilingual switching happens silently on the wire)
 * - Scrolling conversation stream with Audio-Synced Text Reveal, 3-dot orbiting thinking glyph,
 *   native interactive Weather Card (Temperature / Precipitation / Wind tabs), and source domain chips
 * - Flowing luminous aurora bottom glass capsule (`+`, camera, status/type/barge-in, mic toggle, `✕`)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveVoiceExperienceScreen(
    local: LocalModeController,
    onDismiss: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onTriggerPhoto: () -> Unit = {},
) {
    val context = LocalContext.current
    val settingsStore = remember(context) { LiveVoiceSettingsStore.get(context) }
    val settings by settingsStore.state.collectAsState()
    val permissionsPending = remember { LivePermissionRequest() }
    val nativeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionsPending.finish()
    }
    val engine = remember(context, local) {
        AndroidLiveVoiceEngine(context, local) { permissions ->
            permissionsPending.request { nativeLauncher.launch(permissions) }
        }
    }
    val dark = !DswTheme.colors.isLight

    var showQuickSwitcher by remember { mutableStateOf(false) }
    var showInlineInput by remember { mutableStateOf(false) }
    var draftText by remember { mutableStateOf("") }
    var selectedPlaceForMap by remember { mutableStateOf<PlaceCardItem?>(null) }
    val listState = rememberLazyListState()

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true || engine.hasRecordAudioPermission()) {
            engine.startSession()
        }
    }

    LaunchedEffect(Unit) {
        val needed = buildList {
            if (!engine.hasRecordAudioPermission()) add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            engine.startSession()
        }
    }

    DisposableEffect(engine) {
        onDispose { engine.dispose() }
    }

    BackHandler {
        engine.stopAll(playExitChime = true)
        onDismiss()
    }

    val lastTurnLen = engine.turns.lastOrNull()?.revealedLength ?: 0
    LaunchedEffect(engine.turns.size, lastTurnLen, engine.liveTranscript, engine.phase) {
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0) {
            runCatching { listState.animateScrollToItem(total - 1) }
        }
    }

    val activeVoice = settings.activeVoice
    val routeTitle = engine.activeRoute?.displayTitle ?: "Flash"
    val centerStatusLabel = when {
        engine.isMuted -> "已静音"
        engine.phase == LiveVoicePhase.THINKING -> "思考与合成中..."
        engine.phase == LiveVoicePhase.SPEAKING && settings.bargeInSensitivity == io.github.hakunm.deepseekharness.voice.VoiceBargeInSensitivity.TAP_ONLY -> "播报中 · 点击打断"
        engine.phase == LiveVoicePhase.SPEAKING -> "播报中 · 开口打断"
        engine.phase == LiveVoicePhase.LISTENING && engine.usingOnDeviceSenseVoice -> "离线聆听中..."
        engine.phase == LiveVoicePhase.LISTENING -> "正在聆听..."
        else -> "问问 DSH"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // 1. Adaptive Airy Light / Obsidian Dark Aurora Backdrop
        LiveAdaptiveAuroraBackdrop(
            dark = dark,
            phase = engine.phase,
            audioEnergy = engine.audioEnergy,
            palette = activeVoice.orbPalette,
            modifier = Modifier.fillMaxSize(),
        )

        // 2. Always-Visible Live Scrolling Conversation Stream
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = if (local.isTemporaryChat) 144.dp else 112.dp, bottom = 152.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (engine.turns.isEmpty() && engine.liveTranscript.isBlank()) {
                item(key = "live-welcome") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        VoiceOrbBadge(activeVoice.orbPalette, sizeDp = 56)
                        Text(
                            text = if (local.isTemporaryChat) "临时实时会话" else "你好，我是${activeVoice.name}",
                            color = if (dark) Color.White else Color(0xFF111827),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (local.isTemporaryChat) "退出或切换会话后不保存记录 · 直接开口即可自然对话" else "直接开口说中文、英语、日语或韩语，我会即时用同一语言自然回复",
                            color = if (dark) Color.White.copy(alpha = 0.68f) else Color(0xFF475569),
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            modifier = Modifier.padding(horizontal = 18.dp),
                        )
                    }
                }
            }

            items(engine.turns, key = { it.id }) { turn ->
                LiveTurnRow(
                    turn = turn,
                    dark = dark,
                    isThinkingEmpty = !turn.isUser && turn.fullText.isEmpty() && engine.phase == LiveVoicePhase.THINKING,
                    onTapAssistantToBargeIn = if (!turn.isUser && (engine.phase == LiveVoicePhase.SPEAKING || engine.phase == LiveVoicePhase.THINKING)) {
                        { engine.bargeInAndListen() }
                    } else null,
                    onOpenUrl = { url ->
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    },
                    onSelectPlace = { place -> selectedPlaceForMap = place },
                )
            }

            if (engine.liveTranscript.isNotBlank()) {
                item(key = "live-user-draft") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 290.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(if (dark) Color.White.copy(alpha = 0.13f) else Color(0xFFEEF2F7))
                                .border(0.8.dp, Color(0xFF3B82F6).copy(alpha = 0.28f), RoundedCornerShape(20.dp))
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                        ) {
                            Text(
                                text = engine.liveTranscript,
                                color = if (dark) Color.White else Color(0xFF111827),
                                fontSize = 15.5.sp,
                                lineHeight = 22.sp,
                            )
                        }
                    }
                }
            }

            if (engine.phase == LiveVoicePhase.THINKING && engine.turns.lastOrNull()?.isUser != false) {
                item(key = "live-thinking-orbit") {
                    LiveThinkingOrbitDots(dark = dark, modifier = Modifier.padding(vertical = 6.dp))
                }
            }
        }

        // 3. Top Translucent Floating Bar
        LiveTopFloatingBar(
            dark = dark,
            voiceName = activeVoice.name,
            palette = activeVoice.orbPalette,
            modelName = routeTitle,
            isTemporaryChat = local.isTemporaryChat,
            syncTextWithSpeech = settings.syncTextWithSpeech,
            playLiveChimes = settings.playLiveChimes,
            autoReadReplies = engine.autoReadReplies,
            onToggleRead = { engine.toggleAutoRead() },
            showInlineInput = showInlineInput,
            onToggleSyncText = { settingsStore.update { it.copy(syncTextWithSpeech = !it.syncTextWithSpeech) } },
            onToggleChimes = { settingsStore.update { it.copy(playLiveChimes = !it.playLiveChimes) } },
            onToggleInlineInput = { showInlineInput = !showInlineInput },
            onExitTemporaryChat = {
                engine.stopAll(playExitChime = false)
                local.toggleTemporaryChat()
                onDismiss()
            },
            onMenu = {
                engine.stopAll(playExitChime = false)
                onDismiss()
            },
            onSwitchVoice = { showQuickSwitcher = true },
            onOpenSettings = {
                engine.stopAll(playExitChime = false)
                onOpenVoiceSettings()
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // 4. Bottom Hints + Optional Inline Text Input + Luminous Aurora Bottom Capsule
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val senseVoiceState by io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.state.collectAsState()
            val ttsPackStates by io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackManager.states.collectAsState()
            var dismissedKokoroTip by remember { mutableStateOf(false) }
            val kokoroState = ttsPackStates[io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackId.KOKORO_ZH_EN]
                ?: io.github.hakunm.deepseekharness.voice.OnDevicePackInstallState.NotInstalled
            LaunchedEffect(Unit) {
                io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackManager.refreshAll(context)
            }
            LaunchedEffect(senseVoiceState) {
                if (senseVoiceState is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Installed &&
                    engine.needsSenseVoicePack && !engine.isMuted
                ) {
                    engine.startListening()
                }
            }

            // On devices without Google SpeechRecognizer (vivo/Xiaomi/Huawei/OPPO):
            // Offer 1-tap pure on-device SenseVoice 5-language offline ASR pack download (zero API key, zero GMS!)
            val showSenseVoiceCard = engine.needsSenseVoicePack ||
                senseVoiceState is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Downloading
            // Offer 1-tap on-device Kokoro neural TTS download when still on robotic system TTS (never blocks listening!)
            val showKokoroCard = !showSenseVoiceCard && !dismissedKokoroTip && (
                kokoroState is io.github.hakunm.deepseekharness.voice.OnDevicePackInstallState.Downloading ||
                    (settings.ttsEngine == io.github.hakunm.deepseekharness.voice.TtsEngineKind.SYSTEM &&
                        kokoroState !is io.github.hakunm.deepseekharness.voice.OnDevicePackInstallState.Installed)
                )

            AnimatedVisibility(visible = showKokoroCard, enter = fadeIn(), exit = fadeOut()) {
                val dl = kokoroState as? io.github.hakunm.deepseekharness.voice.OnDevicePackInstallState.Downloading
                val fail = kokoroState as? io.github.hakunm.deepseekharness.voice.OnDevicePackInstallState.Failed
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (dark) Color(0xFF141C2B).copy(alpha = 0.86f) else Color.White.copy(alpha = 0.92f),
                    border = BorderStroke(
                        0.8.dp,
                        if (dark) Color.White.copy(alpha = 0.14f) else DswTheme.colors.accent.copy(alpha = 0.24f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = when {
                                        dl != null -> "正在下载本机 Kokoro 神经语音 ${dl.percent}%"
                                        fail != null -> "Kokoro 语音包下载失败"
                                        else -> "升级本机 Kokoro 真人音色（177 MB · 免 Key）"
                                    },
                                    color = if (dark) Color.White else Color(0xFF0F172A),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = when {
                                        dl != null -> "${dl.downloadedBytes / (1024L * 1024L)} / ${dl.totalBytes / (1024L * 1024L)} MB · ${dl.currentFileLabel}"
                                        fail != null -> fail.message
                                        else -> "103 个自然中英神经声线 · 彻底告别安卓机械音 · 完成后自动启用"
                                    },
                                    color = if (dark) Color.White.copy(alpha = 0.66f) else Color(0xFF475569),
                                    fontSize = 11.5.sp,
                                    maxLines = 2,
                                )
                            }
                            if (dl != null) {
                                TextButton(
                                    onClick = {
                                        io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackManager.cancelDownload(
                                            context,
                                            io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackId.KOKORO_ZH_EN,
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("取消", color = Color(0xFFEF4444), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(DswTheme.colors.accent)
                                        .clickable {
                                            io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackManager.startDownload(
                                                context,
                                                io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackId.KOKORO_ZH_EN,
                                                autoActivateIfSystem = true,
                                            )
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text("下载", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .clickable { dismissedKokoroTip = true },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "关闭提示",
                                        tint = if (dark) Color.White.copy(alpha = 0.55f) else Color(0xFF64748B),
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        if (dl != null) {
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { dl.percent / 100f },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                color = DswTheme.colors.accent,
                                trackColor = (if (dark) Color.White else Color(0xFF0F172A)).copy(alpha = 0.12f),
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(visible = showSenseVoiceCard, enter = fadeIn(), exit = fadeOut()) {
                val st = senseVoiceState
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (dark) Color(0xFF141C2B).copy(alpha = 0.88f) else Color.White.copy(alpha = 0.94f),
                    border = BorderStroke(
                        0.85.dp,
                        if (dark) Color.White.copy(alpha = 0.16f) else Color(0xFF3B82F6).copy(alpha = 0.28f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = when (st) {
                                        is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Downloading ->
                                            "正在下载离线语音识别包 ${st.percent}%"
                                        is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Failed ->
                                            "离线语音包下载失败"
                                        else -> "下载离线语音识别包（228 MB）"
                                    },
                                    color = if (dark) Color.White else Color(0xFF0F172A),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = when (st) {
                                        is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Downloading -> {
                                            val dlMb = st.downloadedBytes / (1024L * 1024L)
                                            val totMb = st.totalBytes / (1024L * 1024L)
                                            "$dlMb / $totMb MB · ${st.mirrorLabel} · 完成后自动开始聆听"
                                        }
                                        is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Failed -> st.message
                                        else -> "SenseVoice 五语种模型 · 无需 Google 服务 · 免 API Key · 纯离线运行"
                                    },
                                    color = if (dark) Color.White.copy(alpha = 0.68f) else Color(0xFF475569),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                            if (st is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Downloading) {
                                TextButton(onClick = { io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.cancelDownload(context) }) {
                                    Text("取消", color = Color(0xFFEF4444), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(DswTheme.colors.accent)
                                        .clickable { io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.startDownload(context) }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text("一键下载", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        if (st is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Downloading) {
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { st.percent / 100f },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                color = DswTheme.colors.accent,
                                trackColor = (if (dark) Color.White else Color(0xFF0F172A)).copy(alpha = 0.12f),
                            )
                        }
                    }
                }
            }

            val bannerText = engine.activeToolStatus ?: engine.errorMessage ?: engine.hintMessage
            val showBanner = !showSenseVoiceCard || engine.activeToolStatus != null ||
                engine.errorMessage != null || engine.hintMessage?.contains("不支持工具") == true
            AnimatedVisibility(visible = showBanner && !bannerText.isNullOrBlank() && engine.pendingApproval == null, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    onClick = { showInlineInput = true },
                    shape = RoundedCornerShape(18.dp),
                    color = if (dark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.92f),
                    border = BorderStroke(
                        0.75.dp,
                        if (engine.errorMessage != null) Color(0xFFF59E0B).copy(alpha = 0.45f)
                        else Color(0xFF3B82F6).copy(alpha = 0.24f),
                    ),
                ) {
                    Text(
                        text = bannerText.orEmpty(),
                        color = if (dark) Color.White.copy(alpha = 0.92f) else Color(0xFF1E293B),
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }

            AnimatedVisibility(visible = showInlineInput) {
                LiveInlineTextBar(
                    dark = dark,
                    value = draftText,
                    onValueChange = { draftText = it },
                    onSend = {
                        val trimmed = draftText.trim()
                        if (trimmed.isNotEmpty()) {
                            draftText = ""
                            showInlineInput = false
                            engine.submitUserUtterance(trimmed)
                        }
                    },
                )
            }

            engine.pendingApproval?.let { pending ->
                var expanded by remember(pending.token) { mutableStateOf(false) }
                val (title, compact) = remember(pending.token) { describeVoiceApproval(pending.call) }
                val full = remember(pending.token) {
                    when (pending.call.name) {
                        "write_clipboard", "phone_system_action" -> describeVoiceApproval(pending.call, expanded = true).second
                        else -> compact
                    }
                }
                val summary = if (expanded) full else compact
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (dark) Color(0xED202832) else Color.White.copy(alpha = 0.94f),
                    border = BorderStroke(0.75.dp, DswTheme.colors.borderL2),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("允许$title？", fontSize = 14.sp, color = DswTheme.colors.labelPrimary)
                        if (!summary.isNullOrBlank()) {
                            Text(summary, fontSize = 12.sp, color = DswTheme.colors.labelSecondary,
                                modifier = Modifier.heightIn(max = if (expanded) 180.dp else 86.dp)
                                    .verticalScroll(rememberScrollState()))
                        }
                        if (full != compact) {
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(if (expanded) "收起" else "展开全部")
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { engine.resolveApproval(false, token = pending.token) }) { Text("拒绝") }
                            TextButton(onClick = { engine.resolveApproval(true, token = pending.token) }) { Text("允许本次") }
                            TextButton(onClick = { engine.resolveApproval(true, automatic = true, token = pending.token) }) { Text("允许并切为自动") }
                        }
                    }
                }
            }
            LiveBottomAuroraCapsule(
                dark = dark,
                phase = engine.phase,
                statusLabel = centerStatusLabel,
                isMuted = engine.isMuted,
                audioEnergy = engine.audioEnergy,
                onTapPlus = {
                    engine.stopAll(playExitChime = false)
                    onDismiss()
                    onTriggerPhoto()
                },
                onTapCamera = {
                    engine.stopAll(playExitChime = false)
                    onDismiss()
                    onTriggerPhoto()
                },
                onTapCenter = {
                    if (engine.phase == LiveVoicePhase.SPEAKING || engine.phase == LiveVoicePhase.THINKING) {
                        engine.bargeInAndListen()
                    } else {
                        showInlineInput = !showInlineInput
                    }
                },
                onTapMic = {
                    if (engine.phase == LiveVoicePhase.SPEAKING || engine.phase == LiveVoicePhase.THINKING) {
                        engine.bargeInAndListen()
                    } else {
                        engine.toggleMute()
                    }
                },
                onTapClose = {
                    engine.stopAll(playExitChime = true)
                    onDismiss()
                },
            )
        }
    }

    selectedPlaceForMap?.let { place ->
        PlaceNavigationBottomSheet(
            place = place,
            dark = dark,
            onDismiss = { selectedPlaceForMap = null },
        )
    }

    if (showQuickSwitcher) {
        ModalBottomSheet(
            onDismissRequest = { showQuickSwitcher = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = if (dark) Color(0xFF111827) else Color(0xFFF8FAFC),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "切换实时音色",
                        color = if (dark) Color.White else Color(0xFF0F172A),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = {
                        showQuickSwitcher = false
                        engine.stopAll(playExitChime = false)
                        onOpenVoiceSettings()
                    }) {
                        Text("音色与路由设置")
                    }
                }
                settings.allVoices.forEach { voice ->
                    val selected = voice.id == settings.selectedVoiceId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) DswTheme.colors.accentSoft else Color.Transparent)
                            .clickable {
                                settingsStore.selectVoice(voice.id)
                                showQuickSwitcher = false
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        VoiceOrbBadge(voice.orbPalette, sizeDp = 32)
                        Column(Modifier.weight(1f)) {
                            Text(
                                voice.name,
                                color = if (dark) Color.White else Color(0xFF0F172A),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                voice.subtitle,
                                color = if (dark) Color.White.copy(alpha = 0.65f) else Color(0xFF64748B),
                                fontSize = 12.sp,
                            )
                        }
                        if (selected) Icon(Icons.Outlined.Check, null, tint = DswTheme.colors.accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveAdaptiveAuroraBackdrop(
    dark: Boolean,
    phase: LiveVoicePhase,
    audioEnergy: Float,
    palette: VoiceOrbPalette,
    modifier: Modifier = Modifier,
) {
    // Gate continuous infinite animation strictly to THINKING phase (zero steady-state frame wakeups!)
    val animateThinking = phase == LiveVoicePhase.THINKING && !DswTheme.glass.reduceMotion
    val drift = if (animateThinking) {
        val transition = rememberInfiniteTransition(label = "live-aurora")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
            label = "aurora-drift",
        ).value
    } else 0.75f
    val baseColor = if (dark) Color(0xFF000000) else Color(0xFFFFFFFF)
    val phaseColors = when (phase) {
        LiveVoicePhase.THINKING -> listOf(Color(0xFF60A5FA), Color(0xFF34D399), Color(0xFFFBBF24))
        LiveVoicePhase.SPEAKING -> listOf(Color(0xFF34D399), Color(0xFF38BDF8), Color(0xFF60A5FA))
        LiveVoicePhase.MUTED -> listOf(Color(0xFF94A3B8), Color(0xFF64748B))
        else -> palette.composeColors()
    }
    val glowAlpha = (if (dark) 0.28f else 0.22f) + audioEnergy * 0.16f

    // Exact iOS LiveAdaptiveAuroraBackdrop: pure upper reading canvas + bottom-anchored stretched horizon ellipse
    // (`scaleX = 1.25, scaleY = 0.66, y = 0.96`), spawning 3 soft pastel clouds ONLY during THINKING!
    Canvas(modifier = modifier.background(baseColor)) {
        val w = size.width
        val h = size.height
        val horizonCenter = Offset(w * 0.50f, h * 0.96f)
        val horizonRadius = (w * 0.96f).coerceAtLeast(1f)
        scale(scaleX = 1.25f, scaleY = 0.66f, pivot = horizonCenter) {
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to phaseColors.first().copy(alpha = glowAlpha),
                    0.5f to phaseColors.last().copy(alpha = glowAlpha * 0.55f),
                    1.0f to Color.Transparent,
                    center = horizonCenter,
                    radius = horizonRadius,
                ),
                center = horizonCenter,
                radius = horizonRadius,
            )
        }
        if (phase == LiveVoicePhase.THINKING) {
            val c1 = Offset(w * (0.28f + 0.14f * cos(drift)), h * 0.88f)
            val c2 = Offset(w * (0.72f + 0.12f * sin(drift * 0.8f)), h * 0.86f)
            val c3 = Offset(w * (0.50f + 0.10f * sin(drift * 1.1f)), h * 0.92f)
            drawCircle(
                brush = Brush.radialGradient(listOf(Color(0xFF60A5FA).copy(alpha = glowAlpha * 0.72f), Color.Transparent), center = c1, radius = w * 0.62f),
                center = c1,
                radius = w * 0.62f,
            )
            drawCircle(
                brush = Brush.radialGradient(listOf(Color(0xFF34D399).copy(alpha = glowAlpha * 0.65f), Color.Transparent), center = c2, radius = w * 0.58f),
                center = c2,
                radius = w * 0.58f,
            )
            drawCircle(
                brush = Brush.radialGradient(listOf(Color(0xFFFBBF24).copy(alpha = glowAlpha * 0.55f), Color.Transparent), center = c3, radius = w * 0.52f),
                center = c3,
                radius = w * 0.52f,
            )
        }
    }
}

@Composable
private fun LiveTopFloatingBar(
    dark: Boolean,
    voiceName: String,
    palette: VoiceOrbPalette,
    modelName: String,
    isTemporaryChat: Boolean,
    syncTextWithSpeech: Boolean,
    playLiveChimes: Boolean,
    autoReadReplies: Boolean,
    onToggleRead: () -> Unit,
    showInlineInput: Boolean,
    onToggleSyncText: () -> Unit,
    onToggleChimes: () -> Unit,
    onToggleInlineInput: () -> Unit,
    onExitTemporaryChat: () -> Unit,
    onMenu: () -> Unit,
    onSwitchVoice: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var quickMenuOpen by remember { mutableStateOf(false) }
    val fg = if (dark) Color.White else Color(0xFF111827)
    val pillBg = if (dark) Color(0xFF151C2C).copy(alpha = 0.80f) else Color.White.copy(alpha = 0.84f)
    val pillStroke = if (dark) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.08f)
    val topFade = if (dark) Color(0xFF070B14) else Color(0xFFFDFEFF)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to topFade.copy(alpha = 0.96f),
                        0.55f to topFade.copy(alpha = 0.86f),
                        0.82f to topFade.copy(alpha = 0.44f),
                        1.0f to Color.Transparent,
                    ),
                ),
            )
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left 2-line menu button (=)
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(0.7.dp, pillStroke, CircleShape)
                    .clickable(onClick = onMenu)
                    .semantics { contentDescription = "返回聊天" },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(16.dp)) {
                    val stroke = 1.8.dp.toPx()
                    drawLine(fg, Offset(size.width * 0.12f, size.height * 0.34f), Offset(size.width * 0.88f, size.height * 0.34f), stroke, StrokeCap.Round)
                    drawLine(fg, Offset(size.width * 0.12f, size.height * 0.66f), Offset(size.width * 0.88f, size.height * 0.66f), stroke, StrokeCap.Round)
                }
            }

            // Center Voice Orb + Name · ⚡ Flash Model ⌄
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(0.7.dp, pillStroke, CircleShape)
                    .clickable(onClick = onSwitchVoice)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(palette.composeColors())),
                )
                Text(voiceName, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("·", color = fg.copy(alpha = 0.45f), fontSize = 14.sp)
                Icon(Icons.Outlined.Bolt, null, Modifier.size(14.dp), tint = Color(0xFFF59E0B))
                Text(
                    modelName,
                    color = fg,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 112.dp),
                )
                Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(15.dp), tint = fg.copy(alpha = 0.65f))
            }

            // Right More quick-toggle menu (sync text, chimes, keyboard toggle, voice settings)
            Box {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(pillBg)
                        .border(0.7.dp, pillStroke, CircleShape)
                        .clickable { quickMenuOpen = true }
                        .semantics { contentDescription = "更多实时语音选项" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.MoreHoriz, null, Modifier.size(20.dp), tint = fg)
                }
                DropdownMenu(
                    expanded = quickMenuOpen,
                    onDismissRequest = { quickMenuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(if (syncTextWithSpeech) "✓ 音画同步逐字显现" else "音画同步逐字显现") },
                        onClick = { quickMenuOpen = false; onToggleSyncText() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (autoReadReplies) "✓ 自动朗读回复" else "自动朗读回复") },
                        onClick = { quickMenuOpen = false; onToggleRead() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (playLiveChimes) "✓ 状态谐波提示音" else "状态谐波提示音") },
                        onClick = { quickMenuOpen = false; onToggleChimes() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (showInlineInput) "收起文字输入框" else "切换手动文字输入") },
                        onClick = { quickMenuOpen = false; onToggleInlineInput() },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("语音音色、打断与路由设置…") },
                        onClick = { quickMenuOpen = false; onOpenSettings() },
                    )
                }
            }
        }

        if (isTemporaryChat) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(0.8.dp, DswTheme.colors.accent.copy(alpha = 0.45f), CircleShape)
                    .clickable(onClick = onExitTemporaryChat)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "临时对话 · 不保存记录",
                    color = DswTheme.colors.accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(Icons.Outlined.Close, "退出临时对话", Modifier.size(13.dp), tint = DswTheme.colors.accent)
            }
        }
    }
}

@Composable
private fun LiveTurnRow(
    turn: LiveVoiceTurn,
    dark: Boolean,
    isThinkingEmpty: Boolean,
    onTapAssistantToBargeIn: (() -> Unit)? = null,
    onOpenUrl: (String) -> Unit,
    onSelectPlace: (PlaceCardItem) -> Unit,
) {
    if (turn.isUser) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(
                modifier = Modifier
                    .widthIn(max = 290.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (dark) Color.White.copy(alpha = 0.12f) else Color(0xFFF1F3F5))
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            ) {
                Text(
                    text = turn.fullText,
                    color = if (dark) Color.White else Color(0xFF111827),
                    fontSize = 15.5.sp,
                    lineHeight = 22.sp,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        turn.weatherCard?.let { snapshot ->
            LiveWeatherNativeCard(snapshot = snapshot, dark = dark)
        }
        if (isThinkingEmpty) {
            LiveThinkingOrbitDots(dark = dark, modifier = Modifier.padding(vertical = 4.dp))
        } else if (turn.visibleText.isNotBlank()) {
            Text(
                text = turn.visibleText,
                color = if (dark) Color.White.copy(alpha = 0.94f) else Color(0xFF111827),
                fontSize = 16.sp,
                lineHeight = 25.sp,
                modifier = if (onTapAssistantToBargeIn != null) Modifier.clickable(onClick = onTapAssistantToBargeIn) else Modifier,
            )
        }
        if (turn.places.isNotEmpty()) {
            LivePlaceCardsSection(
                places = turn.places,
                dark = dark,
                onSelectPlace = onSelectPlace,
            )
        }
        if (turn.sources.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                turn.sources.forEach { chip ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (dark) Color.White.copy(alpha = 0.10f) else Color(0xFFE5EAF0))
                            .clickable { onOpenUrl(chip.url) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Outlined.Language, null, Modifier.size(13.dp), tint = Color(0xFF2563EB))
                        Text(
                            chip.domain,
                            color = if (dark) Color.White.copy(alpha = 0.85f) else Color(0xFF334155),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LiveWeatherNativeCard(snapshot: LiveWeatherCardSnapshot, dark: Boolean) {
    var useFahrenheit by remember(snapshot.id) { mutableStateOf(false) }
    var activeTab by remember(snapshot.id) { mutableIntStateOf(0) }
    fun displayTemp(c: Int): Int = if (useFahrenheit) (c * 9.0 / 5.0 + 32.0).roundToInt() else c

    val lang = snapshot.languageCode.lowercase()
    val tabLabels = when {
        lang.startsWith("ja") -> listOf("温度", "降水", "風")
        lang.startsWith("ko") -> listOf("온도", "강수", "풍속")
        lang.startsWith("en") -> listOf("Temperature", "Precipitation", "Wind")
        lang.startsWith("es") -> listOf("Temperatura", "Lluvia", "Viento")
        lang.startsWith("fr") -> listOf("Température", "Pluie", "Vent")
        else -> listOf("温度", "降水", "风")
    }
    val highLowLine = when {
        lang.startsWith("ja") -> "最高: ${displayTemp(snapshot.highTempC)}°  最低: ${displayTemp(snapshot.lowTempC)}°  降水: ${snapshot.precipProbability}%"
        lang.startsWith("ko") -> "최고: ${displayTemp(snapshot.highTempC)}°  최저: ${displayTemp(snapshot.lowTempC)}°  강수: ${snapshot.precipProbability}%"
        lang.startsWith("en") -> "H: ${displayTemp(snapshot.highTempC)}°  L: ${displayTemp(snapshot.lowTempC)}°  Rain: ${snapshot.precipProbability}%"
        lang.startsWith("es") -> "Máx: ${displayTemp(snapshot.highTempC)}°  Mín: ${displayTemp(snapshot.lowTempC)}°  Lluvia: ${snapshot.precipProbability}%"
        lang.startsWith("fr") -> "Max: ${displayTemp(snapshot.highTempC)}°  Min: ${displayTemp(snapshot.lowTempC)}°  Pluie: ${snapshot.precipProbability}%"
        else -> "高: ${displayTemp(snapshot.highTempC)}°  低: ${displayTemp(snapshot.lowTempC)}°  降水: ${snapshot.precipProbability}%"
    }
    val providerFooter = when {
        lang.startsWith("ja") -> "Open-Meteo 天気"
        lang.startsWith("ko") -> "Open-Meteo 날씨"
        lang.startsWith("en") -> "Open-Meteo Weather"
        else -> "Open-Meteo 天气"
    }

    val cardBg = if (dark) Color(0xFF151C2B).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.96f)
    val cardBorder = if (dark) Color.White.copy(alpha = 0.12f) else Color(0xFF0F172A).copy(alpha = 0.07f)
    val primaryText = if (dark) Color.White else Color(0xFF0F172A)
    val secondaryText = if (dark) Color.White.copy(alpha = 0.68f) else Color(0xFF64748B)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
        border = BorderStroke(0.75.dp, cardBorder),
        shadowElevation = if (dark) 0.dp else 4.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                snapshot.locationHeader,
                color = primaryText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val (heroIcon, heroTint) = weatherIconAndTint(snapshot.iconKind, dark)
                Icon(heroIcon, contentDescription = snapshot.conditionText, modifier = Modifier.size(48.dp), tint = heroTint)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${displayTemp(snapshot.currentTempC)}°",
                        color = primaryText,
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Light,
                    )
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (dark) Color.White.copy(alpha = 0.10f) else Color(0xFFF1F5F9))
                            .padding(2.dp),
                    ) {
                        listOf(false to "°C", true to "°F").forEach { (isF, unitLabel) ->
                            val selected = useFahrenheit == isF
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) (if (dark) Color.White.copy(alpha = 0.22f) else Color.White) else Color.Transparent)
                                    .clickable { useFahrenheit = isF }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    unitLabel,
                                    color = if (selected) primaryText else secondaryText,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(snapshot.conditionText, color = primaryText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    highLowLine,
                    color = secondaryText,
                    fontSize = 13.sp,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabLabels.forEachIndexed { idx, label ->
                    val selected = activeTab == idx
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                when {
                                    selected && dark -> Color.White.copy(alpha = 0.18f)
                                    selected -> Color(0xFFE5E7EB)
                                    else -> Color.Transparent
                                },
                            )
                            .clickable { activeTab = idx }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            label,
                            color = if (selected) primaryText else secondaryText,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                snapshot.hourlySlots.take(7).forEach { slot ->
                    val (slotIcon, slotTint) = weatherIconAndTint(slot.iconKind, dark)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(slot.hourLabel, color = primaryText, fontSize = 12.sp)
                        Icon(slotIcon, contentDescription = null, modifier = Modifier.size(20.dp), tint = slotTint)
                        Text(
                            "${slot.precipProbability}%",
                            color = Color(0xFF3B82F6),
                            fontSize = 11.5.sp,
                        )
                        val metric = when (activeTab) {
                            1 -> "${slot.precipProbability}%"
                            2 -> "${slot.windKmh}"
                            else -> "${displayTemp(slot.tempC)}°"
                        }
                        Text(metric, color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            Text(providerFooter, color = secondaryText.copy(alpha = 0.85f), fontSize = 12.sp)
        }
    }
}

@Composable
internal fun ChatCompactPlacesBar(
    places: List<PlaceCardItem>,
    dark: Boolean,
    onSelectPlace: (PlaceCardItem) -> Unit,
) {
    if (places.isEmpty()) return
    var isExpanded by remember(places) { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 90f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "compactPlacesChevron",
    )
    val previewNames = places.take(2).joinToString("、") { it.name }
    val suffix = if (places.size > 2) {
        " " + androidx.compose.ui.res.stringResource(
            io.github.hakunm.deepseekharness.R.string.places_compact_more,
            places.size,
        )
    } else ""
    val headerBg = if (dark) Color.White.copy(alpha = 0.07f) else Color(0xFFF1F5F9)
    val headerBorder = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
    val primaryText = if (dark) Color.White.copy(alpha = 0.92f) else Color(0xFF0F172A)
    val headerText = if (dark) Color.White.copy(alpha = 0.86f) else Color(0xFF334155)
    val secondaryText = if (dark) Color.White.copy(alpha = 0.65f) else Color(0xFF64748B)
    val rowBg = if (dark) Color.White.copy(alpha = 0.05f) else Color(0xFFF8FAFC)
    val rowBorder = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    val navChipBg = if (dark) Color(0xFF2563EB).copy(alpha = 0.22f) else Color(0xFFDBEAFE)
    val navChipFg = if (dark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(headerBg)
                .border(0.6.dp, headerBorder, RoundedCornerShape(12.dp))
                .clickable { isExpanded = !isExpanded }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.LocationOn,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = Color(0xFF2563EB),
            )
            Text(
                text = previewNames + suffix,
                color = headerText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = chevronRotation },
                tint = secondaryText,
            )
        }

        AnimatedVisibility(visible = isExpanded) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                places.forEach { place ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(rowBg)
                            .border(0.6.dp, rowBorder, RoundedCornerShape(10.dp))
                            .clickable { onSelectPlace(place) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = place.name,
                                    color = primaryText,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                place.formattedDistance?.let { dist ->
                                    Text(
                                        text = dist,
                                        color = secondaryText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                            if (place.address.isNotBlank()) {
                                Text(
                                    text = place.address,
                                    color = secondaryText,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(navChipBg)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.NearMe,
                                contentDescription = null,
                                modifier = Modifier.size(11.dp),
                                tint = navChipFg,
                            )
                            Text(
                                text = androidx.compose.ui.res.stringResource(
                                    io.github.hakunm.deepseekharness.R.string.places_compact_navigate,
                                ),
                                color = navChipFg,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LivePlaceCardsSection(
    places: List<PlaceCardItem>,
    dark: Boolean,
    onSelectPlace: (PlaceCardItem) -> Unit,
) {
    val primaryText = if (dark) Color.White else Color(0xFF0F172A)
    val secondaryText = if (dark) Color.White.copy(alpha = 0.72f) else Color(0xFF475569)
    val dividerColor = if (dark) Color.White.copy(alpha = 0.10f) else Color(0xFF0F172A).copy(alpha = 0.08f)

    Column(modifier = Modifier.fillMaxWidth()) {
        places.forEachIndexed { idx, place ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectPlace(place) }
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                LivePlaceThumbnail(place = place, dark = dark)

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    // Dotted-underlined venue title (ChatGPT parity)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = place.name,
                            color = primaryText,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Canvas(modifier = Modifier.fillMaxWidth(0.75f).height(1.5.dp)) {
                            drawLine(
                                color = primaryText.copy(alpha = 0.42f),
                                start = Offset(0f, size.height / 2f),
                                end = Offset(size.width, size.height / 2f),
                                strokeWidth = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f), 0f),
                            )
                        }
                    }

                    if (place.rating != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Outlined.Star, null, Modifier.size(14.dp), tint = Color(0xFFF59E0B))
                            Text(
                                text = buildString {
                                    append(String.format(java.util.Locale.US, "%.1f", place.rating))
                                    place.reviewCount?.let { append(" ($it)") }
                                },
                                color = secondaryText,
                                fontSize = 12.5.sp,
                            )
                        }
                    }

                    if (place.summary.isNotBlank()) {
                        Text(
                            text = place.summary,
                            color = primaryText.copy(alpha = 0.88f),
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val hint = place.subtitleHint?.takeIf { it.isNotBlank() }
                        if (hint != null) {
                            Text(
                                text = hint,
                                color = secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (dark) Color.White.copy(alpha = 0.12f) else Color(0xFFEFF3F8))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(Icons.Outlined.NearMe, null, Modifier.size(11.dp), tint = Color(0xFF2563EB))
                            Text(
                                text = place.sourceDomainLabel ?: "导航",
                                color = if (dark) Color.White.copy(alpha = 0.85f) else Color(0xFF334155),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            if (idx < places.lastIndex) {
                HorizontalDivider(color = dividerColor, thickness = 0.6.dp)
            }
        }
    }
}

@Composable
private fun LivePlaceThumbnail(place: PlaceCardItem, dark: Boolean) {
    var bitmap by remember(place.id, place.thumbnailUrl) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(place.id, place.thumbnailUrl) {
        bitmap = AndroidLivePlaceService.loadThumbnailBitmap(place)
    }

    Box(
        modifier = Modifier
            .size(width = 106.dp, height = 88.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (dark) Color(0xFF1E293B) else Color(0xFFEBF2F7))
            .border(0.6.dp, if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = place.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // Crisp offline styled vector mini-map card (never blank gray!)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRect(if (dark) Color(0xFF172133) else Color(0xFFF3F5F1))
                // Park & water blocks
                drawRoundRect(
                    color = if (dark) Color(0xFF1D352B) else Color(0xFFD6ECD2),
                    topLeft = Offset(w * 0.06f, h * 0.08f),
                    size = Size(w * 0.36f, h * 0.34f),
                    cornerRadius = CornerRadius(10f, 10f),
                )
                drawRoundRect(
                    color = if (dark) Color(0xFF1A3148) else Color(0xFFCDE5F8),
                    topLeft = Offset(w * 0.62f, h * 0.56f),
                    size = Size(w * 0.34f, h * 0.36f),
                    cornerRadius = CornerRadius(10f, 10f),
                )
                // Road network
                val roadColor = if (dark) Color(0xFF2D3B52) else Color.White
                val arterialColor = if (dark) Color(0xFF475569) else Color(0xFFFCE39D)
                drawLine(roadColor, Offset(0f, h * 0.30f), Offset(w, h * 0.36f), strokeWidth = 5f)
                drawLine(roadColor, Offset(w * 0.36f, 0f), Offset(w * 0.28f, h), strokeWidth = 5f)
                drawLine(arterialColor, Offset(0f, h * 0.64f), Offset(w, h * 0.50f), strokeWidth = 8f)
                drawLine(arterialColor, Offset(w * 0.60f, 0f), Offset(w * 0.72f, h), strokeWidth = 7f)
                // Glowing red pin
                val cx = w * 0.52f
                val cy = h * 0.48f
                drawCircle(Color(0xFFEF4444).copy(alpha = 0.22f), radius = 18f, center = Offset(cx, cy))
                drawCircle(Color.White, radius = 10f, center = Offset(cx, cy))
                drawCircle(Color(0xFFEF4444), radius = 7f, center = Offset(cx, cy))
                drawCircle(Color.White, radius = 2.5f, center = Offset(cx, cy))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaceNavigationBottomSheet(
    place: PlaceCardItem,
    dark: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val apps = remember(context) { MapNavigationUriBuilder.availableApps(context) }
    val fg = if (dark) Color.White else Color(0xFF0F172A)
    val sub = if (dark) Color.White.copy(alpha = 0.68f) else Color(0xFF64748B)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = if (dark) Color(0xFF111827) else Color(0xFFF8FAFC),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Outlined.LocationOn, null, Modifier.size(22.dp), tint = Color(0xFFEF4444))
                Column(Modifier.weight(1f)) {
                    Text(place.name, color = fg, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    val subtitle = listOfNotNull(place.formattedDistance, place.address.takeIf { it.isNotBlank() }).joinToString(" · ")
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, color = sub, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            HorizontalDivider(color = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f))

            apps.forEach { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (dark) Color.White.copy(alpha = 0.06f) else Color.White)
                        .clickable {
                            MapNavigationUriBuilder.openInMapApp(context, place, app)
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Outlined.Map, null, Modifier.size(20.dp), tint = Color(0xFF2563EB))
                    Text(
                        "用 ${app.displayNameZh} 打开",
                        color = fg,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Outlined.OpenInNew, null, Modifier.size(16.dp), tint = sub)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (dark) Color.White.copy(alpha = 0.08f) else Color(0xFFE2E8F0).copy(alpha = 0.65f))
                        .clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("address", "${place.name} ${place.address}".trim()))
                            Toast.makeText(context, "已复制地址", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                        .padding(vertical = 11.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp), tint = fg)
                    Spacer(Modifier.width(6.dp))
                    Text("复制地址", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                if (!place.sourceUrl.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (dark) Color.White.copy(alpha = 0.08f) else Color(0xFFE2E8F0).copy(alpha = 0.65f))
                            .clickable {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(place.sourceUrl))) }
                                onDismiss()
                            }
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Language, null, Modifier.size(16.dp), tint = fg)
                        Spacer(Modifier.width(6.dp))
                        Text("查看官网", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

private fun weatherIconAndTint(kind: WeatherIconKind, dark: Boolean): Pair<ImageVector, Color> = when (kind) {
    WeatherIconKind.SUN -> Icons.Outlined.WbSunny to Color(0xFFF59E0B)
    WeatherIconKind.MOON -> Icons.Outlined.NightsStay to if (dark) Color(0xFFFCD34D) else Color(0xFF6366F1)
    WeatherIconKind.PARTLY_CLOUDY_DAY -> Icons.Outlined.WbCloudy to Color(0xFFF59E0B)
    WeatherIconKind.PARTLY_CLOUDY_NIGHT -> Icons.Outlined.WbCloudy to if (dark) Color(0xFFA5B4FC) else Color(0xFF4F46E5)
    WeatherIconKind.CLOUD -> Icons.Outlined.Cloud to if (dark) Color(0xFFCBD5E1) else Color(0xFF64748B)
    WeatherIconKind.FOG -> Icons.Outlined.Grain to if (dark) Color(0xFF94A3B8) else Color(0xFF64748B)
    WeatherIconKind.DRIZZLE, WeatherIconKind.RAIN -> Icons.Outlined.WaterDrop to Color(0xFF2563EB)
    WeatherIconKind.SNOW -> Icons.Outlined.AcUnit to Color(0xFF38BDF8)
    WeatherIconKind.THUNDER -> Icons.Outlined.Thunderstorm to Color(0xFFF97316)
}

/** Exact iOS `LiveThinkingOrbitDots`: 3 horizontal wave-bouncing dots (`5.5dp`, `4dp` gap, ±3.5dp Y-bounce + scale). */
@Composable
private fun LiveThinkingOrbitDots(dark: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "orbit-dots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing), RepeatMode.Restart),
        label = "orbit-phase",
    )
    val dotColor = if (dark) Color.White.copy(alpha = 0.84f) else Color(0xFF475569)
    Row(
        modifier = modifier.height(22.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until 3) {
            val wave = sin(phase - i * 0.85f).toFloat()
            val yOffsetDp = (-3.5f * wave).dp
            val dotScale = 0.92f + 0.14f * wave
            Box(
                modifier = Modifier
                    .offset(y = yOffsetDp)
                    .size(5.5.dp)
                    .graphicsLayer {
                        scaleX = dotScale
                        scaleY = dotScale
                    }
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = (0.62f + 0.38f * ((wave + 1f) * 0.5f)).coerceIn(0.4f, 1f))),
            )
        }
    }
}

@Composable
private fun LiveInlineTextBar(
    dark: Boolean,
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val bg = if (dark) Color(0xFF151C2C).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.95f)
    val fg = if (dark) Color.White else Color(0xFF0F172A)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(bg)
            .border(0.75.dp, DswTheme.colors.accent.copy(alpha = 0.35f), CircleShape)
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text("输入文字实时语音回复（支持中/英/日/韩或天气查询）…", color = fg.copy(alpha = 0.48f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = fg, fontSize = 15.sp),
                cursorBrush = SolidColor(DswTheme.colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(if (value.isNotBlank()) DswTheme.colors.accent else fg.copy(alpha = 0.1f))
                .clickable(enabled = value.isNotBlank(), onClick = onSend),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.ArrowUpward, "发送", Modifier.size(18.dp), tint = if (value.isNotBlank()) Color.White else fg.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun LiveBottomAuroraCapsule(
    dark: Boolean,
    phase: LiveVoicePhase,
    statusLabel: String,
    isMuted: Boolean,
    audioEnergy: Float,
    onTapPlus: () -> Unit,
    onTapCamera: () -> Unit,
    onTapCenter: () -> Unit,
    onTapMic: () -> Unit,
    onTapClose: () -> Unit,
) {
    val animateThinking = phase == LiveVoicePhase.THINKING && !DswTheme.glass.reduceMotion
    val shift = if (animateThinking) {
        val transition = rememberInfiniteTransition(label = "capsule-aurora")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "capsule-shift",
        ).value
    } else 0.5f
    val fg = if (dark) Color.White else Color(0xFF0F172A)
    val baseBg = if (dark) Color(0xFF141B2B).copy(alpha = 0.84f) else Color.White.copy(alpha = 0.88f)
    val glowShadowColor = when (phase) {
        LiveVoicePhase.THINKING -> Color(0xFF38BDF8)
        LiveVoicePhase.SPEAKING -> Color(0xFF10B981)
        else -> Color(0xFF2563EB)
    }
    // Exact iOS LiveBottomGlassCapsule: frosted glass + lower-half luminous aurora ribbon (0.45..1.0) + colored glow shadow!
    val lowerRibbonBrush = when (phase) {
        LiveVoicePhase.THINKING -> Brush.verticalGradient(
            0.00f to Color.Transparent,
            0.44f to Color.Transparent,
            0.76f to Color(0xFF3B82F6).copy(alpha = (if (dark) 0.34f else 0.24f) + shift * 0.14f),
            1.00f to Color(0xFFF59E0B).copy(alpha = if (dark) 0.42f else 0.28f),
        )
        LiveVoicePhase.SPEAKING -> Brush.verticalGradient(
            0.00f to Color.Transparent,
            0.45f to Color.Transparent,
            0.78f to Color(0xFF38BDF8).copy(alpha = (if (dark) 0.32f else 0.22f) + audioEnergy * 0.16f),
            1.00f to Color(0xFF10B981).copy(alpha = (if (dark) 0.40f else 0.28f) + audioEnergy * 0.16f),
        )
        else -> Brush.verticalGradient(
            0.00f to Color.Transparent,
            0.45f to Color.Transparent,
            0.78f to Color(0xFF60A5FA).copy(alpha = (if (dark) 0.26f else 0.18f) + audioEnergy * 0.16f),
            1.00f to Color(0xFF2563EB).copy(alpha = (if (dark) 0.38f else 0.26f) + audioEnergy * 0.18f),
        )
    }
    val rimBrush = Brush.linearGradient(
        colors = if (dark) {
            listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.08f), glowShadowColor.copy(alpha = 0.42f))
        } else {
            listOf(Color.White.copy(alpha = 0.92f), glowShadowColor.copy(alpha = 0.24f), Color.White.copy(alpha = 0.72f))
        },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .graphicsLayer {
                shadowElevation = 20.dp.toPx()
                shape = CircleShape
                ambientShadowColor = glowShadowColor.copy(alpha = if (dark) 0.42f else 0.26f)
                spotShadowColor = glowShadowColor.copy(alpha = if (dark) 0.42f else 0.26f)
            }
            .clip(CircleShape)
            .background(baseBg)
            .background(lowerRibbonBrush)
            .border(1.dp, rimBrush, CircleShape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CapsuleIconBtn(Icons.Outlined.Add, "附件", fg, onTapPlus)
        CapsuleIconBtn(Icons.Outlined.Videocam, "拍照", fg, onTapCamera)

        Box(
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .clip(CircleShape)
                .clickable(onClick = onTapCenter),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = statusLabel,
                color = fg,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Circular Mic toggle
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(
                    if (isMuted) Color(0xFFEF4444).copy(alpha = 0.16f)
                    else Color(0xFF3B82F6).copy(alpha = if (dark) 0.34f else 0.18f),
                )
                .clickable(onClick = onTapMic)
                .semantics { contentDescription = if (isMuted) "取消静音" else "静音" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (isMuted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (isMuted) Color(0xFFEF4444) else Color(0xFF2563EB),
            )
        }

        CapsuleIconBtn(Icons.Outlined.Close, "结束实时语音", fg, onTapClose)
    }
}

@Composable
private fun CapsuleIconBtn(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(21.dp), tint = tint)
    }
}

internal class LivePermissionRequest {
    private var permissionResult: CompletableDeferred<Unit>? = null

    suspend fun request(launch: () -> Unit) {
        permissionResult?.await()
        val result = CompletableDeferred<Unit>()
        permissionResult = result
        try {
            launch()
        } catch (failure: Exception) {
            finish()
            throw failure
        }
        result.await()
    }

    fun finish() {
        val pending = permissionResult ?: return
        permissionResult = null
        pending.complete(Unit)
    }
}
