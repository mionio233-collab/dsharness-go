package io.github.hakunm.deepseekharness.ui.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.local.LocalProviderStore
import io.github.hakunm.deepseekharness.ui.LocalModeController
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.hakunm.deepseekharness.voice.AndroidLiveVoiceEngine
import io.github.hakunm.deepseekharness.voice.ExpressiveTtsClient
import io.github.hakunm.deepseekharness.voice.LiveVoiceModelRouter
import io.github.hakunm.deepseekharness.voice.LiveVoiceRoutingMode
import io.github.hakunm.deepseekharness.voice.LiveVoiceSettingsStore
import io.github.hakunm.deepseekharness.voice.OnDeviceNeuralTtsEngine
import io.github.hakunm.deepseekharness.voice.OnDevicePackInstallState
import io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackCatalog
import io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackId
import io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackManager
import io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackSpec
import io.github.hakunm.deepseekharness.voice.PcmAudioTools
import io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState
import io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager
import io.github.hakunm.deepseekharness.voice.TtsEngineKind
import io.github.hakunm.deepseekharness.voice.VoiceBargeInSensitivity
import io.github.hakunm.deepseekharness.voice.VoiceOrbPalette
import io.github.hakunm.deepseekharness.voice.VoicePersonaStyle
import io.github.hakunm.deepseekharness.voice.VoiceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import android.content.Intent
import io.github.hakunm.deepseekharness.voice.VoiceTurnPace

/**
 * Full Real-Time Live Voice Settings section:
 * - Voice Gallery (built-in presets + custom uploaded reference voices with edit/delete & audition)
 * - Upload MP3/WAV/M4A reference audio to create a named custom voice profile
 * - Fastest Flash Model Auto-Router across all configured providers with API keys
 * - Persona style, speech rate, barge-in sensitivity, Audio-Synced Text Reveal, and chimes
 */
@Composable
fun LiveVoiceSettingsSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { LiveVoiceSettingsStore.get(context) }
    val settings by store.state.collectAsState()
    val local = remember(context) { LocalModeController.get(context) }
    val providers = remember(context) { LocalProviderStore(context).load() }
    val rankedModels = remember(providers, local.provider?.id, settings.ttftHistoryMs) {
        LiveVoiceModelRouter.rankedCandidates(providers, local.provider?.id, settings.ttftHistoryMs)
    }
    val resolvedRoute = remember(providers, local.provider, local.model, settings) {
        LiveVoiceModelRouter.resolveRoute(providers, local.provider, local.model, settings)
    }
    val colors = DswTheme.colors
    val isLight = colors.isLight

    val scope = rememberCoroutineScope()
    var ttsReady by remember { mutableStateOf(false) }
    var syncingVoiceId by remember { mutableStateOf<String?>(null) }
    var showApiKey by remember { mutableStateOf(false) }
    var apiKeyDraft by remember(settings.ttsEngine) { mutableStateOf(store.loadTtsApiKey(settings.ttsEngine)) }
    val previewTts = remember(context) {
        TextToSpeech(context) { status -> ttsReady = (status == TextToSpeech.SUCCESS) }
    }
    DisposableEffect(previewTts) {
        onDispose { runCatching { previewTts.stop(); previewTts.shutdown() } }
    }

    var auditioningVoiceId by remember { mutableStateOf<String?>(null) }

    fun audition(voice: VoiceProfile) {
        val sample = if (voice.languageTag.startsWith("en", true)) {
            if (settings.supportsInlineEmotionCues) "[happy] Hi, I'm ${voice.name}! [chuckling] Ready for a natural real-time chat."
            else "Hi, I'm ${voice.name}. Ready for a natural real-time conversation."
        } else {
            if (settings.supportsInlineEmotionCues) "[happy] 你好呀，我是${voice.name}！[chuckling] 很高兴和你实时语音聊天。"
            else "你好，我是${voice.name}，很高兴和你实时语音聊天。"
        }
        // 1. On-Device Offline Neural TTS (Kokoro 103 voices / ZipVoice zero-shot cloning — zero API key!)
        val onDeviceEngine = when {
            settings.ttsEngine == TtsEngineKind.ON_DEVICE_ZIPVOICE &&
                !voice.referenceAudioPath.isNullOrBlank() &&
                OnDeviceTtsPackManager.isInstalled(context, OnDeviceTtsPackId.ZIPVOICE_ZH_EN) -> TtsEngineKind.ON_DEVICE_ZIPVOICE
            settings.ttsEngine == TtsEngineKind.ON_DEVICE_KOKORO &&
                OnDeviceTtsPackManager.isInstalled(context, OnDeviceTtsPackId.KOKORO_ZH_EN) -> TtsEngineKind.ON_DEVICE_KOKORO
            settings.ttsEngine == TtsEngineKind.ON_DEVICE_ZIPVOICE &&
                OnDeviceTtsPackManager.isInstalled(context, OnDeviceTtsPackId.KOKORO_ZH_EN) -> TtsEngineKind.ON_DEVICE_KOKORO
            else -> null
        }
        if (onDeviceEngine != null) {
            scope.launch(Dispatchers.IO) {
                withContext(Dispatchers.Main) { auditioningVoiceId = voice.id }
                try {
                    val pcmAudio = OnDeviceNeuralTtsEngine.synthesize(
                        context = context,
                        engine = onDeviceEngine,
                        text = sample,
                        voice = voice,
                        speed = settings.speechRate,
                    ).getOrThrow()
                    val pcm = pcmAudio.samples
                    val sr = pcmAudio.sampleRate
                    if (pcm.isNotEmpty()) {
                        val track = AudioTrack.Builder()
                            .setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build(),
                            )
                            .setAudioFormat(
                                AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(sr)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build(),
                            )
                            .setBufferSizeInBytes(pcm.size * 2)
                            .setTransferMode(AudioTrack.MODE_STATIC)
                            .build()
                        track.write(pcm, 0, pcm.size)
                        track.play()
                        kotlinx.coroutines.delay((pcm.size * 1000L / sr) + 120L)
                        track.stop()
                        track.release()
                    }
                } catch (err: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "本机试听失败：${err.message}", Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    withContext(Dispatchers.Main) {
                        if (auditioningVoiceId == voice.id) auditioningVoiceId = null
                    }
                }
            }
            return
        }
        if (settings.ttsEngine.isCloudOrSelfHosted && store.isExpressiveTtsReady(settings)) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val refBytes = voice.referenceAudioPath?.let { File(it).takeIf(File::isFile)?.readBytes() }
                    val audio = ExpressiveTtsClient.synthesizeSpeech(
                        text = sample,
                        voice = voice,
                        settings = settings,
                        apiKey = store.loadTtsApiKey(settings.ttsEngine),
                        referenceAudioBytes = refBytes,
                        lowLatency = true,
                    )
                    if (audio.isWav24k) {
                        val pcm = PcmAudioTools.parsePcm16MonoWav(audio.bytes, 24_000)?.let { PcmAudioTools.trimSilenceAndFade(it) }
                        if (pcm != null && pcm.isNotEmpty()) {
                            val track = AudioTrack.Builder()
                                .setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_MEDIA)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                        .build(),
                                )
                                .setAudioFormat(
                                    AudioFormat.Builder()
                                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                        .setSampleRate(24_000)
                                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                        .build(),
                                )
                                .setBufferSizeInBytes(pcm.size * 2)
                                .setTransferMode(AudioTrack.MODE_STATIC)
                                .build()
                            track.write(pcm, 0, pcm.size)
                            track.play()
                            kotlinx.coroutines.delay((pcm.size * 1000L / 24_000L) + 120L)
                            track.stop(); track.release()
                            return@runCatching
                        }
                    }
                    val tmp = File(context.cacheDir, "audition-${voice.id}.mp3")
                    tmp.writeBytes(audio.bytes)
                    val mp = android.media.MediaPlayer()
                    mp.setDataSource(tmp.absolutePath)
                    mp.prepare()
                    mp.start()
                    while (mp.isPlaying) kotlinx.coroutines.delay(50L)
                    mp.release(); tmp.delete()
                }.onFailure { err ->
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "试听失败：${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            return
        }
        if (!ttsReady) return
        val locale = if (voice.languageTag.startsWith("en", true)) Locale.US else Locale.SIMPLIFIED_CHINESE
        runCatching {
            previewTts.language = locale
            previewTts.setPitch(voice.pitch)
            previewTts.setSpeechRate((settings.speechRate * voice.rateMultiplier).coerceIn(0.6f, 1.8f))
            previewTts.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "audition-${voice.id}")
        }
    }

    var showCreateCustom by remember { mutableStateOf(false) }
    var editingCustom by remember { mutableStateOf<VoiceProfile?>(null) }
    var deletingCustom by remember { mutableStateOf<VoiceProfile?>(null) }
    val senseVoiceState by SenseVoiceModelManager.state.collectAsState()
    val ttsPackStates by OnDeviceTtsPackManager.states.collectAsState()
    val preferHfMirror by OnDeviceTtsPackManager.preferHfMirror.collectAsState()
    LaunchedEffect(Unit) {
        SenseVoiceModelManager.refreshState(context)
        OnDeviceTtsPackManager.refreshAll(context)
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 0. Unified On-Device Offline Neural Voice & ASR Packs (1:1 iOS OnDeviceVoiceModelCatalog parity!)
        VoiceSettingsCard(
            title = "本机离线神经语音包（免 API Key）",
            subtitle = "下载后直接在手机本地运行真人级神经语音合成、零样本声音克隆与五语种离线听写，彻底告别机械音与无系统语音服务限制",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("下载镜像源", color = colors.labelSecondary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        onClick = { OnDeviceTtsPackManager.setPreferHfMirror(true) },
                        shape = CircleShape,
                        color = if (preferHfMirror) colors.accent else colors.bgLayer1,
                        border = BorderStroke(0.75.dp, if (preferHfMirror) colors.accent else colors.borderL2),
                    ) {
                        Text(
                            "HF 国内镜像",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            color = if (preferHfMirror) Color.White else colors.labelPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Surface(
                        onClick = { OnDeviceTtsPackManager.setPreferHfMirror(false) },
                        shape = CircleShape,
                        color = if (!preferHfMirror) colors.accent else colors.bgLayer1,
                        border = BorderStroke(0.75.dp, if (!preferHfMirror) colors.accent else colors.borderL2),
                    ) {
                        Text(
                            "HuggingFace",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            color = if (!preferHfMirror) Color.White else colors.labelPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // 0a. On-Device Neural TTS Packs (Kokoro 103 voices + ZipVoice zero-shot cloning)
            OnDeviceTtsPackCatalog.all.forEach { spec ->
                val packState = ttsPackStates[spec.id] ?: OnDevicePackInstallState.NotInstalled
                val isInstalled = packState is OnDevicePackInstallState.Installed
                val isActiveEngine = isInstalled && settings.ttsEngine == spec.engine
                OnDeviceVoicePackRow(
                    title = spec.nameZh,
                    sizeLabel = spec.sizeLabel,
                    extraTag = if (spec.supportsCloning) "支持克隆" else "103 音色",
                    extraTagColor = if (spec.supportsCloning) Color(0xFFEC4899) else colors.accent,
                    subtitle = spec.subtitleZh,
                    isInstalled = isInstalled,
                    isActive = isActiveEngine,
                    isDownloading = packState is OnDevicePackInstallState.Downloading,
                    downloadPercent = (packState as? OnDevicePackInstallState.Downloading)?.percent ?: 0,
                    downloadDetail = (packState as? OnDevicePackInstallState.Downloading)?.let { dl ->
                        val dlMb = dl.downloadedBytes / (1024L * 1024L)
                        val totMb = dl.totalBytes / (1024L * 1024L)
                        "$dlMb / $totMb MB · ${dl.currentFileLabel} · ${dl.mirrorLabel}"
                    },
                    errorMessage = (packState as? OnDevicePackInstallState.Failed)?.message,
                    activeActionLabel = if (isActiveEngine) "使用中" else "启用",
                    onDownload = { OnDeviceTtsPackManager.startDownload(context, spec.id, autoActivateIfSystem = true) },
                    onCancel = { OnDeviceTtsPackManager.cancelDownload(context, spec.id) },
                    onActivate = {
                        store.update { it.copy(ttsEngine = spec.engine) }
                        OnDeviceNeuralTtsEngine.warmUpIfInstalled(context, spec.engine)
                        Toast.makeText(context, "已启用 ${spec.nameZh}", Toast.LENGTH_SHORT).show()
                    },
                    onDelete = {
                        OnDeviceTtsPackManager.deletePack(context, spec.id)
                        Toast.makeText(context, "已删除 ${spec.nameZh}", Toast.LENGTH_SHORT).show()
                    },
                )
            }

            // 0b. SenseVoice 5-Language Offline ASR Pack
            val sv = senseVoiceState
            val svInstalled = sv is SenseVoiceInstallState.Installed
            OnDeviceVoicePackRow(
                title = "SenseVoice 五语种听写",
                sizeLabel = "228 MB",
                extraTag = "离线识别",
                extraTagColor = Color(0xFF10B981),
                subtitle = "228 MB · 中/英/日/韩/粤自动秒辨 · 无需 Google 服务 · 免 API Key · MIT",
                isInstalled = svInstalled,
                isActive = svInstalled,
                isDownloading = sv is SenseVoiceInstallState.Downloading,
                downloadPercent = (sv as? SenseVoiceInstallState.Downloading)?.percent ?: 0,
                downloadDetail = (sv as? SenseVoiceInstallState.Downloading)?.let { dl ->
                    val dlMb = dl.downloadedBytes / (1024L * 1024L)
                    val totMb = dl.totalBytes / (1024L * 1024L)
                    "$dlMb / $totMb MB · ${dl.mirrorLabel} · 支持断点续传"
                },
                errorMessage = (sv as? SenseVoiceInstallState.Failed)?.message,
                activeActionLabel = "使用中",
                onDownload = { SenseVoiceModelManager.startDownload(context) },
                onCancel = { SenseVoiceModelManager.cancelDownload(context) },
                onActivate = {},
                onDelete = {
                    SenseVoiceModelManager.deletePack(context)
                    Toast.makeText(context, "已删除离线语音识别包", Toast.LENGTH_SHORT).show()
                },
            )
        }

        // 1. Voice Gallery + Custom Voice Cloning/Upload
        VoiceSettingsCard(
            title = "实时语音音色库",
            subtitle = "选择真人感预设音色，或上传 MP3 / WAV / M4A 参考音频创建专属自定义声音",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "自定义声音 (${settings.customVoices.size})",
                    color = colors.labelSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                OutlinedButton(
                    onClick = { showCreateCustom = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(16.dp))
                    Text("上传参考音频", Modifier.padding(start = 4.dp), fontSize = 12.5.sp)
                }
            }

            if (settings.customVoices.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    settings.customVoices.forEach { voice ->
                        VoiceProfileRow(
                            voice = voice,
                            selected = settings.selectedVoiceId == voice.id,
                            onSelect = { store.selectVoice(voice.id) },
                            onAudition = { audition(voice) },
                            onEdit = { editingCustom = voice },
                            onDelete = { deletingCustom = voice },
                        )
                    }
                }
                HorizontalDivider(color = colors.borderL2, modifier = Modifier.padding(vertical = 4.dp))
            }

            Text(
                "精选预置音色",
                color = colors.labelSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VoiceProfile.builtInPresets.forEach { voice ->
                    VoiceProfileRow(
                        voice = voice,
                        selected = settings.selectedVoiceId == voice.id,
                        onSelect = { store.selectVoice(voice.id) },
                        onAudition = { audition(voice) },
                    )
                }
            }
            val active = settings.activeVoice
            if (active.isCustom && settings.ttsEngine.isCloudOrSelfHosted && store.isExpressiveTtsReady(settings) && !active.referenceAudioPath.isNullOrBlank()) {
                val remoteId = active.remoteVoiceIdsByEngine[settings.ttsEngine.name].orEmpty()
                if (remoteId.isEmpty()) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                syncingVoiceId = active.id
                                val (_, outcome) = store.syncCustomVoiceForCurrentEngine(active)
                                syncingVoiceId = null
                                val msg = when (outcome) {
                                    is LiveVoiceSettingsStore.CustomVoiceSyncOutcome.RegisteredCloud -> "已注册到 ${settings.ttsEngine.shortLabelZh} 云端音色库"
                                    LiveVoiceSettingsStore.CustomVoiceSyncOutcome.EnabledInlineZeroShot -> "已自动启用零样本直连克隆（当前 Key 无建库权限，已直接可用）"
                                    LiveVoiceSettingsStore.CustomVoiceSyncOutcome.AlreadySynced -> "已同步参考声音"
                                    is LiveVoiceSettingsStore.CustomVoiceSyncOutcome.Failed -> "同步失败：${outcome.message}"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = syncingVoiceId == null,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (syncingVoiceId == active.id) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.CloudUpload, null, Modifier.size(16.dp))
                        }
                        Text("将「${active.name}」参考音频同步注册到 ${settings.ttsEngine.shortLabelZh}", Modifier.padding(start = 6.dp), fontSize = 12.5.sp)
                    }
                } else if (remoteId == "inline" && settings.ttsEngine == TtsEngineKind.FISH_AUDIO) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF10B981).copy(alpha = 0.10f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Outlined.Check, null, Modifier.size(15.dp), tint = Color(0xFF10B981))
                        Text(
                            "已启用 Fish 零样本直连克隆（免云端建库，直接可用）",
                            color = colors.labelSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                scope.launch {
                                    syncingVoiceId = active.id
                                    val (_, outcome) = store.syncCustomVoiceForCurrentEngine(active, forceRetryCloud = true)
                                    syncingVoiceId = null
                                    val msg = when (outcome) {
                                        is LiveVoiceSettingsStore.CustomVoiceSyncOutcome.RegisteredCloud -> "已升级注册到 Fish 云端音色库"
                                        LiveVoiceSettingsStore.CustomVoiceSyncOutcome.EnabledInlineZeroShot -> "Key 暂未开启 models:write，继续使用零样本直连克隆"
                                        is LiveVoiceSettingsStore.CustomVoiceSyncOutcome.Failed -> "云端建库失败：${outcome.message}"
                                        LiveVoiceSettingsStore.CustomVoiceSyncOutcome.AlreadySynced -> ""
                                    }
                                    if (msg.isNotEmpty()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = syncingVoiceId == null,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("云端建库", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 1b. Speech Synthesis Engine (On-Device Offline Kokoro/ZipVoice + Cloud Expressive TTS)
        VoiceSettingsCard(
            title = "语音合成引擎（本机离线 / 云端高情感）",
            subtitle = "默认推荐使用「本机 Kokoro（免 Key）」或「本机 ZipVoice 克隆（免 Key）」纯离线运行；也支持 Fish Audio / MiniMax / 硅基流动等云端高情感引擎",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TtsEngineKind.entries.forEach { engine ->
                    val selected = settings.ttsEngine == engine
                    Surface(
                        onClick = {
                            AndroidLiveVoiceEngine.clearCloudBlock(engine)
                            store.update { it.copy(ttsEngine = engine, ttsModelId = "", ttsBaseUrl = "") }
                            if (engine.isOnDevice) {
                                OnDeviceNeuralTtsEngine.warmUpIfInstalled(context, engine)
                            }
                        },
                        shape = CircleShape,
                        color = if (selected) colors.accent else colors.bgLayer1,
                        border = BorderStroke(0.75.dp, if (selected) colors.accent else colors.borderL2),
                    ) {
                        Text(
                            engine.shortLabelZh,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                            color = if (selected) Color.White else colors.labelPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            if (settings.ttsEngine.isOnDevice) {
                val packId = OnDeviceTtsPackCatalog.packIdFor(settings.ttsEngine)
                val ready = packId != null && ttsPackStates[packId] is OnDevicePackInstallState.Installed
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (ready) Color(0xFF10B981).copy(alpha = 0.10f) else colors.bgLayer1)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (ready) {
                            if (settings.ttsEngine == TtsEngineKind.ON_DEVICE_ZIPVOICE) {
                                "ZipVoice 离线克隆已就绪 · 选择上方自定义参考音色即可零样本克隆发声（未选自定义音色时自动用 Kokoro）"
                            } else {
                                "Kokoro 103 音色已就绪 · 实时语音与对话朗读均走纯离线 24kHz 神经人声（免 API Key）"
                            }
                        } else {
                            "尚未下载「${settings.ttsEngine.shortLabelZh}」模型包，请点击上方对应卡片一键下载后即可离线发声"
                        },
                        color = colors.labelSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (!ready && packId != null) {
                        TextButton(
                            onClick = { OnDeviceTtsPackManager.startDownload(context, packId, autoActivateIfSystem = true) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("立即下载", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (settings.ttsEngine.isCloudOrSelfHosted) {
                OutlinedTextField(
                    value = settings.ttsModelId,
                    onValueChange = { v -> store.update { it.copy(ttsModelId = v) } },
                    label = { Text("语音模型 ID（默认 ${settings.ttsEngine.defaultModel}）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = settings.ttsBaseUrl,
                    onValueChange = { v -> store.update { it.copy(ttsBaseUrl = v) } },
                    label = { Text("Base URL（默认 ${settings.ttsEngine.defaultBaseUrl}）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = { v ->
                        apiKeyDraft = v
                        AndroidLiveVoiceEngine.clearCloudBlock(settings.ttsEngine)
                        store.saveTtsApiKey(settings.ttsEngine, v)
                    },
                    label = { Text("${settings.ttsEngine.shortLabelZh} 独立语音 API Key") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(if (showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 2. Fastest Flash Model Auto-Router
        VoiceSettingsCard(
            title = "极速 Flash 模型自动路由",
            subtitle = "开启实时语音时自动跳过慢速思考模型，从所有已填 API Key 的服务商中择优选择响应最快的 Flash 模型",
        ) {
            val routeBg = if (isLight) Color(0xFFEFF6FF) else Color(0xFF172554).copy(alpha = 0.55f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(routeBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Bolt, null, Modifier.size(18.dp), tint = Color(0xFFF59E0B))
                Column(Modifier.weight(1f)) {
                    Text(
                        resolvedRoute?.let { "${it.displayTitle} · ${it.tierLabelZh}" } ?: "尚未配置可用 API Key",
                        color = colors.labelPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        resolvedRoute?.let { route ->
                            buildString {
                                append("服务商：${route.provider.name}")
                                route.averageTTFTMs?.let { append(" · 实测首字 ${it}ms") }
                            }
                        } ?: "前往「本机 API 服务商」添加 Key 后自动启用极速路由",
                        color = colors.labelSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LiveVoiceRoutingMode.entries.forEach { mode ->
                    val selected = settings.routingMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) colors.accentSoft else Color.Transparent)
                            .clickable { store.update { it.copy(routingMode = mode) } }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            mode.labelZh,
                            modifier = Modifier.weight(1f),
                            color = colors.labelPrimary,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = colors.accent)
                    }
                }
            }

            if (settings.routingMode == LiveVoiceRoutingMode.PINNED_MODEL && rankedModels.isNotEmpty()) {
                HorizontalDivider(color = colors.borderL2)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    rankedModels.take(10).forEach { cand ->
                        val picked = settings.pinnedProviderId == cand.provider.id && settings.pinnedModelId == cand.modelId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (picked) colors.accentSoft else Color.Transparent)
                                .clickable {
                                    store.update {
                                        it.copy(pinnedProviderId = cand.provider.id, pinnedModelId = cand.modelId)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(cand.displayTitle, color = colors.labelPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                Text("${cand.provider.name} · ${cand.tierLabelZh}", color = colors.labelTertiary, fontSize = 11.5.sp)
                            }
                            if (picked) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = colors.accent)
                        }
                    }
                }
            }
        }

        // 3. Conversational Persona, Rate, Barge-in & Live UX Toggles
        VoiceSettingsCard(
            title = "对话风格与实时交互",
            subtitle = "实时语音会自动根据你开口的语言即时切换回复语种（中 / 英 / 日 / 韩等），且不显示多余语种标签",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VoicePersonaStyle.entries.forEach { persona ->
                    val selected = settings.personaStyle == persona
                    Surface(
                        onClick = { store.update { it.copy(personaStyle = persona) } },
                        shape = CircleShape,
                        color = if (selected) colors.accent else colors.bgLayer1,
                        border = BorderStroke(0.75.dp, if (selected) colors.accent else colors.borderL2),
                    ) {
                        Text(
                            persona.labelZh,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            color = if (selected) Color.White else colors.labelPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("播报语速", color = colors.labelPrimary, fontSize = 14.sp)
                    Text(String.format(Locale.US, "%.2fx", settings.speechRate), color = colors.labelSecondary, fontSize = 13.sp)
                }
                Slider(
                    value = settings.speechRate,
                    onValueChange = { value -> store.update { it.copy(speechRate = value) } },
                    valueRange = 0.75f..1.45f,
                )
            }

            HorizontalDivider(color = colors.borderL2)

            Text("断句节奏", color = colors.labelPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VoiceTurnPace.entries.forEach { pace ->
                    val selected = settings.turnPace == pace
                    Surface(
                        onClick = { store.update { it.copy(turnPace = pace) } },
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                        color = if (selected) colors.accent else colors.bgLayer1,
                        border = BorderStroke(0.75.dp, if (selected) colors.accent else colors.borderL2),
                    ) {
                        Text(
                            "${pace.labelZh} " + String.format(Locale.US, "%.2fs", pace.silenceMs / 1000.0),
                            modifier = Modifier.padding(vertical = 9.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = if (selected) Color.White else colors.labelPrimary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            Text("打断灵敏度（Barge-in）", color = colors.labelPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                VoiceBargeInSensitivity.entries.forEach { sens ->
                    val selected = settings.bargeInSensitivity == sens
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) colors.accentSoft else Color.Transparent)
                            .clickable { store.update { it.copy(bargeInSensitivity = sens) } }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(sens.labelZh, color = colors.labelPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text(sens.subtitleZh, color = colors.labelTertiary, fontSize = 11.5.sp)
                        }
                        if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = colors.accent)
                    }
                }
            }

            HorizontalDivider(color = colors.borderL2)

            LiveVoiceToggleRow(
                title = "音画同步逐字显现",
                subtitle = "像 Gemini Live 一样随语音播报实时展开正文，而不是一次性堆出全文",
                checked = settings.syncTextWithSpeech,
                onCheckedChange = { enabled -> store.update { it.copy(syncTextWithSpeech = enabled) } },
            )
            LiveVoiceToggleRow(
                title = "状态谐波提示音",
                subtitle = "思考开始、天气卡片弹出及退出会话时播放轻柔提示音",
                checked = settings.playLiveChimes,
                onCheckedChange = { enabled -> store.update { it.copy(playLiveChimes = enabled) } },
            )
            HorizontalDivider(color = colors.borderL2)
            LiveVoiceToggleRow(
                title = "本机匿名语音诊断",
                subtitle = "仅在本机保留最近 500 条事件和耗时，不含正文、录音、定位或密钥。",
                checked = settings.diagnosticsEnabled,
                onCheckedChange = { enabled -> store.update { it.copy(diagnosticsEnabled = enabled) } },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val data = store.diagnostics.exportJsonl()
                    if (data.isBlank()) {
                        android.widget.Toast.makeText(context, "暂无诊断记录", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, data)
                        }
                        context.startActivity(Intent.createChooser(share, "分享匿名语音诊断"))
                    }
                }) { Text("导出分享") }
                TextButton(onClick = {
                    store.diagnostics.clear()
                    android.widget.Toast.makeText(context, "已清空诊断记录", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("清空记录") }
            }
        }
    }

    if (showCreateCustom) {
        CustomVoiceEditorDialog(
            initial = null,
            onDismiss = { showCreateCustom = false },
            onSave = { name, uri, transcript, palette, pitch ->
                store.importCustomVoice(name, uri, transcript, palette, pitch)
                showCreateCustom = false
            },
        )
    }

    editingCustom?.let { existing ->
        CustomVoiceEditorDialog(
            initial = existing,
            onDismiss = { editingCustom = null },
            onSave = { name, uri, transcript, palette, pitch ->
                store.updateCustomVoice(existing.id, name, transcript, palette, pitch, newAudioUri = uri)
                editingCustom = null
            },
        )
    }

    deletingCustom?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingCustom = null },
            title = { Text("删除自定义声音") },
            text = { Text("确定要删除「${target.name}」及其本地参考音频吗？") },
            dismissButton = { TextButton(onClick = { deletingCustom = null }) { Text("取消") } },
            confirmButton = {
                Button(onClick = {
                    store.deleteCustomVoice(target.id)
                    deletingCustom = null
                }) { Text("删除") }
            },
        )
    }
}

@Composable
private fun VoiceSettingsCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    val colors = DswTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = if (colors.isLight) Color.White.copy(alpha = 0.85f) else colors.bgLayer1,
        border = BorderStroke(0.75.dp, colors.borderL2),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = colors.labelPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = colors.labelSecondary, fontSize = 12.5.sp, lineHeight = 18.sp)
            }
            content()
        }
    }
}

@Composable
internal fun VoiceOrbBadge(palette: VoiceOrbPalette, sizeDp: Int = 28) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(Brush.linearGradient(palette.composeColors())),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.GraphicEq, null, Modifier.size((sizeDp * 0.56f).dp), tint = Color.White)
    }
}

@Composable
private fun VoiceProfileRow(
    voice: VoiceProfile,
    selected: Boolean,
    onSelect: () -> Unit,
    onAudition: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val colors = DswTheme.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) colors.accentSoft else Color.Transparent)
            .border(
                if (selected) 1.25.dp else 0.6.dp,
                if (selected) colors.accent else colors.borderL2,
                shape,
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VoiceOrbBadge(voice.orbPalette, sizeDp = 34)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(voice.name, color = colors.labelPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                if (voice.isCustom) {
                    Text(
                        "自定义",
                        color = colors.accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            if (voice.subtitle.isNotBlank()) {
                Text(voice.subtitle, color = colors.labelSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onAudition, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.PlayArrow, "试听", Modifier.size(18.dp), tint = colors.accent)
        }
        if (onEdit != null) {
            IconButton(onClick = onEdit, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.Edit, "编辑", Modifier.size(16.dp), tint = colors.labelSecondary)
            }
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.DeleteOutline, "删除", Modifier.size(16.dp), tint = colors.danger)
            }
        }
    }
}

@Composable
private fun LiveVoiceToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = DswTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.labelPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = colors.labelTertiary, fontSize = 12.sp, lineHeight = 17.sp)
        }
        io.github.hakunm.deepseekharness.ui.glass.DshSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun CustomVoiceEditorDialog(
    initial: VoiceProfile?,
    onDismiss: () -> Unit,
    onSave: (name: String, audioUri: Uri?, transcript: String, palette: VoiceOrbPalette, pitch: Float) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var transcript by remember(initial) { mutableStateOf(initial?.referenceTranscript.orEmpty()) }
    var palette by remember(initial) { mutableStateOf(initial?.orbPalette ?: VoiceOrbPalette.AURORA) }
    var pitch by remember(initial) { mutableFloatStateOf(initial?.pitch ?: 1.0f) }
    var pickedUri by remember(initial) { mutableStateOf<Uri?>(null) }
    var pickedLabel by remember(initial) { mutableStateOf(initial?.referenceFileName) }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pickedUri = uri
            pickedLabel = uri.lastPathSegment?.substringAfterLast('/') ?: "已选择参考音频"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建自定义声音" else "编辑自定义声音") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("音色名称") },
                    placeholder = { Text("例如：温柔播音员 / 我的声音") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (initial == null) {
                    OutlinedButton(
                        onClick = { audioPicker.launch(arrayOf("audio/*")) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.AudioFile, null, Modifier.size(18.dp))
                        Text(
                            pickedLabel ?: "选择参考音频（MP3 / WAV / M4A）",
                            modifier = Modifier.padding(start = 6.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (!initial.referenceFileName.isNullOrBlank()) {
                    Text("参考音频：${initial.referenceFileName}", fontSize = 12.sp, color = DswTheme.colors.labelSecondary)
                }
                OutlinedTextField(
                    value = transcript,
                    onValueChange = { transcript = it },
                    label = { Text("参考音频文字（选填）") },
                    placeholder = { Text("填写音频里朗读的句子可提高音色还原度") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VoiceOrbPalette.entries.forEach { p ->
                        val active = palette == p
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(p.composeColors()))
                                .border(if (active) 2.5.dp else 0.dp, if (active) DswTheme.colors.labelPrimary else Color.Transparent, CircleShape)
                                .clickable { palette = p },
                        )
                    }
                }
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("声调音高", fontSize = 13.sp)
                        Text(String.format(Locale.US, "%.2f", pitch), fontSize = 12.sp, color = DswTheme.colors.labelSecondary)
                    }
                    Slider(value = pitch, onValueChange = { pitch = it }, valueRange = 0.75f..1.30f)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        confirmButton = {
            Button(
                onClick = { onSave(name.ifBlank { "我的声音" }, pickedUri, transcript, palette, pitch) },
                enabled = name.isNotBlank() || pickedUri != null || initial != null,
            ) { Text("保存") }
        },
    )
}

@Composable
private fun OnDeviceVoicePackRow(
    title: String,
    sizeLabel: String,
    extraTag: String,
    extraTagColor: Color,
    subtitle: String,
    isInstalled: Boolean,
    isActive: Boolean,
    isDownloading: Boolean,
    downloadPercent: Int,
    downloadDetail: String?,
    errorMessage: String?,
    activeActionLabel: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onActivate: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = DswTheme.colors
    val green = Color(0xFF10B981)
    val cardBg = if (isActive) green.copy(alpha = 0.09f) else colors.bgLayer1
    val cardBorder = if (isActive) green.copy(alpha = 0.42f) else colors.borderL2

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .background(cardBg)
            .border(0.85.dp, cardBorder, RoundedCornerShape(15.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        title,
                        color = colors.labelPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.labelPrimary.copy(alpha = 0.08f))
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                    ) {
                        Text(sizeLabel, color = colors.labelSecondary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(extraTagColor.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                    ) {
                        Text(extraTag, color = extraTagColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    subtitle,
                    color = colors.labelSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }

            if (isDownloading) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444).copy(alpha = 0.14f))
                        .clickable { onCancel() }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text("取消", color = Color(0xFFEF4444), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            } else if (isInstalled) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (isActive) green else colors.accent.copy(alpha = 0.15f))
                            .clickable(enabled = !isActive) { onActivate() }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(
                            activeActionLabel,
                            color = if (isActive) Color.White else colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(colors.labelPrimary.copy(alpha = 0.07f))
                            .clickable { onDelete() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "删除模型包",
                            tint = colors.labelSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.accent)
                        .clickable { onDownload() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("下载", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (isDownloading) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { downloadPercent / 100f },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = colors.accent,
                    trackColor = colors.borderL2,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        downloadDetail.orEmpty(),
                        color = colors.labelSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "$downloadPercent%",
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Text(
                errorMessage,
                color = Color(0xFFEF4444),
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
