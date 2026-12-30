package io.github.hakunm.deepseekharness.ui.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Native in-app voice input phases modeled directly after ccch1mneyyy/dsh-go's
 * `VoicePlugin.kt` + `voice_controller.dart` + `voice_widgets.dart`.
 * Never launches the system Google Voice Activity popup.
 */
internal enum class NativeVoicePhase {
    IDLE,
    LISTENING,
    TRANSCRIBING,
}

@Stable
internal class NativeVoiceController(
    context: Context,
    private val onDraftChange: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pcmScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate,
    )
    private var recognizer: SpeechRecognizer? = null
    private var pcmRecordJob: kotlinx.coroutines.Job? = null
    private var pcmTranscribeJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var pcmRecordingActive: Boolean = false
    private val pcmLock = Any()
    private val pcmChunks = ArrayList<FloatArray>()
    private var usingSenseVoicePcm: Boolean = false
    private var baseDraft: String = ""
    private var pendingAutoSend: Boolean = false
    private var onAutoSendCallback: ((String) -> Unit)? = null
    private var finalTimeoutRunnable: Runnable? = null

    var phase by mutableStateOf(NativeVoicePhase.IDLE)
        private set
    var cancelling by mutableStateOf(false)
    var level by mutableFloatStateOf(0f)
        private set
    var partialText by mutableStateOf("")
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var needsSenseVoicePack by mutableStateOf(false)
        private set

    val isActive: Boolean
        get() = phase != NativeVoicePhase.IDLE

    fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun showNotice(message: String) {
        notice = message
    }

    fun clearNotice() {
        notice = null
    }

    fun startListening(currentDraft: String) {
        if (isActive) return
        if (!hasRecordPermission()) {
            notice = "请先授予麦克风权限，再点击麦克风说话"
            return
        }

        // Priority 1: Pure on-device SenseVoice 5-language offline ASR (works on ALL Android phones, no GMS / no API key!)
        if (io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.isInstalled(appContext)) {
            releaseRecognizer()
            needsSenseVoicePack = false
            usingSenseVoicePcm = true
            baseDraft = currentDraft
            partialText = ""
            cancelling = false
            level = 0.08f
            notice = null
            phase = NativeVoicePhase.LISTENING
            io.github.hakunm.deepseekharness.voice.OnDeviceSenseVoiceRecognizer.warmUpIfInstalled(appContext)
            startSenseVoicePcmCapture()
            return
        }

        // Priority 2: System SpeechRecognizer (GMS devices)
        usingSenseVoicePcm = false
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            needsSenseVoicePack = true
            io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.refreshState(appContext)
            notice = "当前设备无系统语音识别，点击下载 SenseVoice 离线语音包即可免 API Key 使用"
            return
        }
        needsSenseVoicePack = false
        releaseRecognizer()
        baseDraft = currentDraft
        partialText = ""
        cancelling = false
        level = 0.08f
        notice = null

        val created = runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
        if (created == null) {
            notice = "无法初始化原生语音识别器"
            return
        }
        recognizer = created
        phase = NativeVoicePhase.LISTENING

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        }

        created.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (recognizer !== created) return
                level = 0.12f
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
                if (recognizer !== created || phase != NativeVoicePhase.LISTENING) return
                // Matching dsh-go VoicePlugin.kt: roughly -2..10 dB normalized to 0..1
                level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (recognizer !== created) return
                if (phase == NativeVoicePhase.LISTENING) {
                    phase = NativeVoicePhase.TRANSCRIBING
                    level = 0f
                }
            }

            override fun onError(error: Int) {
                if (recognizer !== created) return
                val fallback = partialText.trim()
                val wasCancelling = cancelling
                releaseRecognizer()
                phase = NativeVoicePhase.IDLE
                cancelling = false
                level = 0f
                if (wasCancelling) {
                    onDraftChange(baseDraft)
                    return
                }
                if (fallback.isNotEmpty()) {
                    commitText(fallback)
                } else {
                    onDraftChange(baseDraft)
                    notice = voiceErrorMessage(error)
                }
            }

            override fun onResults(results: Bundle?) {
                if (recognizer !== created) return
                val recognized = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                    .ifBlank { partialText.trim() }
                val wasCancelling = cancelling
                releaseRecognizer()
                phase = NativeVoicePhase.IDLE
                cancelling = false
                level = 0f
                if (wasCancelling) {
                    onDraftChange(baseDraft)
                    return
                }
                if (recognized.isNotEmpty()) {
                    commitText(recognized)
                } else {
                    onDraftChange(baseDraft)
                    notice = "未识别到语音内容，请靠近麦克风重试"
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (recognizer !== created || cancelling) return
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (text.isNotEmpty()) {
                    partialText = text
                    previewDraft(text)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val started = runCatching { created.startListening(intent) }
        if (started.isFailure) {
            releaseRecognizer()
            phase = NativeVoicePhase.IDLE
            level = 0f
            notice = "启动原生语音识别失败，请检查麦克风权限"
        }
    }

    fun finishListening(autoSend: Boolean = false, onAutoSend: ((String) -> Unit)? = null) {
        if (!isActive) return
        if (cancelling) {
            cancelListening()
            return
        }
        // If already transcribing an in-flight SenseVoice/system buffer, upgrade autoSend without cancelling it.
        if (phase == NativeVoicePhase.TRANSCRIBING) {
            if (autoSend) {
                pendingAutoSend = true
                onAutoSendCallback = onAutoSend
            }
            return
        }
        pendingAutoSend = autoSend
        onAutoSendCallback = onAutoSend
        phase = NativeVoicePhase.TRANSCRIBING
        level = 0f

        if (usingSenseVoicePcm) {
            pcmRecordingActive = false
            val recordJob = pcmRecordJob
            pcmRecordJob = null
            pcmTranscribeJob?.cancel()
            pcmTranscribeJob = pcmScope.launch {
                runCatching { recordJob?.join() }
                val mergedPcm = drainCollectedPcm()
                val result = io.github.hakunm.deepseekharness.voice.OnDeviceSenseVoiceRecognizer
                    .transcribe(appContext, mergedPcm)
                usingSenseVoicePcm = false
                phase = NativeVoicePhase.IDLE
                val spoken = result?.text?.trim().orEmpty()
                if (spoken.isNotEmpty()) {
                    commitText(spoken)
                } else {
                    pendingAutoSend = false
                    onAutoSendCallback = null
                    onDraftChange(baseDraft)
                    notice = "未识别到语音内容，请靠近麦克风重试"
                }
            }
            return
        }

        runCatching { recognizer?.stopListening() }
        cancelTimeout()
        val runnable = Runnable {
            if (phase == NativeVoicePhase.TRANSCRIBING) {
                val settled = partialText.trim()
                releaseRecognizer()
                phase = NativeVoicePhase.IDLE
                if (settled.isNotEmpty()) commitText(settled)
                else {
                    pendingAutoSend = false
                    onAutoSendCallback = null
                    onDraftChange(baseDraft)
                }
            }
        }
        finalTimeoutRunnable = runnable
        mainHandler.postDelayed(runnable, 1800L)
    }

    private fun startSenseVoicePcmCapture() {
        synchronized(pcmLock) { pcmChunks.clear() }
        pcmRecordingActive = true
        pcmRecordJob?.cancel()
        pcmRecordJob = pcmScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val recorder = io.github.hakunm.deepseekharness.voice.PcmMicrophoneHelper.create16kRecorder(preferCommunication = false)
            if (recorder == null) {
                pcmRecordingActive = false
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    usingSenseVoicePcm = false
                    phase = NativeVoicePhase.IDLE
                    level = 0f
                    notice = "无法初始化麦克风录音，请检查麦克风权限"
                }
                return@launch
            }
            val (aec, ns) = io.github.hakunm.deepseekharness.voice.PcmMicrophoneHelper.attachAudioEffects(recorder.audioSessionId)
            val shortBuf = ShortArray(640) // 40ms @ 16kHz
            val maxSamples = 16_000 * 60 // 60s max single dictation clip
            var collected = 0
            try {
                recorder.startRecording()
                while (pcmRecordingActive && kotlinx.coroutines.currentCoroutineContext().isActive && collected < maxSamples) {
                    val read = recorder.read(shortBuf, 0, shortBuf.size)
                    if (read <= 0) {
                        delay(15L)
                        continue
                    }
                    val fChunk = FloatArray(read)
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = shortBuf[i] / 32768f
                        fChunk[i] = s
                        sumSq += s * s
                    }
                    synchronized(pcmLock) { pcmChunks.add(fChunk) }
                    collected += read
                    val rms = kotlin.math.sqrt(sumSq / read.coerceAtLeast(1)).toFloat()
                    val norm = ((rms - 0.004f) / 0.14f).coerceIn(0f, 1f)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        if (phase == NativeVoicePhase.LISTENING) {
                            level = norm
                        }
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { recorder.release() }
            }
        }
    }

    private fun drainCollectedPcm(): FloatArray {
        val snapshot = synchronized(pcmLock) {
            val copy = pcmChunks.toList()
            pcmChunks.clear()
            copy
        }
        val total = snapshot.sumOf { it.size }
        if (total == 0) return FloatArray(0)
        val out = FloatArray(total)
        var offset = 0
        for (c in snapshot) {
            c.copyInto(out, offset)
            offset += c.size
        }
        return out
    }

    fun cancelListening() {
        val hadActive = isActive
        releaseRecognizer()
        phase = NativeVoicePhase.IDLE
        cancelling = false
        pendingAutoSend = false
        onAutoSendCallback = null
        level = 0f
        partialText = ""
        if (hadActive) {
            onDraftChange(baseDraft)
        }
    }

    fun dispose() {
        releaseRecognizer()
        pcmScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        phase = NativeVoicePhase.IDLE
        cancelling = false
        pendingAutoSend = false
        onAutoSendCallback = null
        level = 0f
    }

    private fun previewDraft(spoken: String) {
        onDraftChange(DictationTextMerger.merge(baseDraft, spoken))
    }

    private fun commitText(spoken: String) {
        val merged = DictationTextMerger.merge(baseDraft, spoken)
        val shouldSend = pendingAutoSend
        val callback = onAutoSendCallback
        pendingAutoSend = false
        onAutoSendCallback = null
        onDraftChange(merged)
        partialText = ""
        if (shouldSend && merged.isNotBlank()) {
            callback?.invoke(merged)
        }
    }

    private fun cancelTimeout() {
        finalTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        finalTimeoutRunnable = null
    }

    private fun releaseRecognizer() {
        cancelTimeout()
        pcmRecordingActive = false
        pcmRecordJob?.cancel()
        pcmRecordJob = null
        pcmTranscribeJob?.cancel()
        pcmTranscribeJob = null
        synchronized(pcmLock) { pcmChunks.clear() }
        usingSenseVoicePcm = false
        val r = recognizer ?: return
        recognizer = null
        runCatching { r.cancel() }
        runCatching { r.destroy() }
    }

    companion object {
        fun voiceErrorMessage(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音识别网络超时"
            SpeechRecognizer.ERROR_NETWORK -> "语音识别需要网络连接"
            SpeechRecognizer.ERROR_AUDIO -> "麦克风录音失败，请重试"
            SpeechRecognizer.ERROR_SERVER -> "语音识别服务暂不可用"
            SpeechRecognizer.ERROR_CLIENT -> "语音识别客户端异常"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "未检测到说话声"
            SpeechRecognizer.ERROR_NO_MATCH -> "没听清，请按住再说一次"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别正忙，请稍候"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少麦克风权限"
            else -> "语音识别中断（错误码 $code）"
        }
    }
}

@Composable
internal fun rememberNativeVoiceController(
    onDraftChange: (String) -> Unit,
): Pair<NativeVoiceController, () -> Unit> {
    val context = LocalContext.current
    val latestOnDraft by rememberUpdatedState(onDraftChange)
    val controller = remember(context) {
        NativeVoiceController(context) { latestOnDraft(it) }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            controller.showNotice("麦克风已就绪，长按语音键即可说话")
        } else {
            controller.showNotice("未授予麦克风权限，无法使用原生语音输入")
        }
    }

    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }

    LaunchedEffect(controller.notice, controller.needsSenseVoicePack) {
        if (controller.notice != null && !controller.needsSenseVoicePack) {
            delay(2800L)
            controller.clearNotice()
        }
    }

    val requestPerm = remember(permissionLauncher) {
        { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
    }
    return controller to requestPerm
}

/**
 * 5 vertical stadium sound bars matching ccch1mneyyy/dsh-go `VoiceWaveform`
 * (`3dp` wide, `3.5dp` gap, `4dp..24dp` height, newest RMS shifts in from the right).
 */
@Composable
internal fun NativeVoiceWaveformBars(
    level: Float,
    active: Boolean,
    color: Color = DswTheme.colors.accent,
    modifier: Modifier = Modifier,
) {
    val history = remember { mutableStateListOf(0.12f, 0.20f, 0.16f, 0.24f, 0.14f) }
    LaunchedEffect(level, active) {
        if (active) {
            val next = level.coerceIn(0.08f, 1f)
            if (history.size >= 5) history.removeAt(0)
            history.add(next)
        } else {
            for (i in history.indices) history[i] = 0.08f
        }
    }
    // Gentle organic idle pulse while waiting for speech so bars feel alive even in quiet rooms
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        var tick = 0
        while (true) {
            delay(110L)
            tick++
            val floor = 0.10f + 0.08f * kotlin.math.abs(kotlin.math.sin(tick * 0.65f))
            val sample = maxOf(level, floor).coerceIn(0.08f, 1f)
            if (history.size >= 5) history.removeAt(0)
            history.add(sample)
        }
    }

    Row(
        modifier = modifier.height(28.dp),
        horizontalArrangement = Arrangement.spacedBy(3.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        history.forEachIndexed { index, sample ->
            val targetH = if (active) (4f + sample * 20f).dp else 4.dp
            val animatedH by animateDpAsState(
                targetValue = targetH,
                animationSpec = tween(durationMillis = 90),
                label = "voice-bar-$index",
            )
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(animatedH)
                    .clip(CircleShape)
                    .background(color.copy(alpha = if (active) 0.90f else 0.35f)),
            )
        }
    }
}

/**
 * Circular `✕` cancel button replacing `+` while dictating (matching dsh-go `VoiceCancelKey`).
 */
@Composable
internal fun NativeVoiceCancelButton(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLight = DswTheme.colors.isLight
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(
                if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f)
                else Color.White.copy(alpha = 0.12f),
            )
            .clickable(onClick = onCancel)
            .semantics { contentDescription = "取消语音输入" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Outlined.Close,
            contentDescription = "取消语音输入",
            modifier = Modifier.size(20.dp),
            tint = DswTheme.colors.labelPrimary,
        )
    }
}

/**
 * Exact iOS 17-band inline vocal spectrum voiceprint (`DshInlineDictationWaveform`):
 * Quiet room rests as crisp 2.4dp micro-dots (`2.2dp` wide, `5.5dp` gap);
 * speech excites center vowel bands & outer consonant bands cleanly inside the composer pill.
 */
@Composable
internal fun DshInlineDictationWaveform(
    level: Float,
    active: Boolean,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val barCount = 17
    val bands = remember { mutableStateListOf<Float>().apply { repeat(barCount) { add(0f) } } }
    LaunchedEffect(active) {
        if (!active) {
            for (i in 0 until barCount) bands[i] = 0f
            return@LaunchedEffect
        }
        var phase = 0f
        while (true) {
            delay(65L)
            phase += 0.42f
            val baseEnergy = level.coerceIn(0f, 1f)
            val center = (barCount - 1) / 2f
            for (i in 0 until barCount) {
                val dist = kotlin.math.abs(i - center) / center
                val bell = (1f - dist * dist * 0.65f).coerceIn(0.18f, 1f)
                val harmonic = 0.55f + 0.45f * kotlin.math.abs(kotlin.math.sin(phase + i * 0.72f))
                val target = if (baseEnergy > 0.04f) {
                    (baseEnergy * bell * harmonic).coerceIn(0.06f, 1f)
                } else {
                    (0.03f * harmonic).coerceIn(0f, 0.08f)
                }
                bands[i] = bands[i] * 0.35f + target * 0.65f
            }
        }
    }

    val barColor = if (isDark) Color.White.copy(alpha = 0.80f) else Color(0xFF1F2937).copy(alpha = 0.80f)
    Row(
        modifier = modifier.height(34.dp),
        horizontalArrangement = Arrangement.spacedBy(5.5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until barCount) {
            val h by animateDpAsState(
                targetValue = (2.4f + bands[i].coerceIn(0f, 1f) * 20f).dp,
                animationSpec = tween(durationMillis = 75),
                label = "dictation-band-$i",
            )
            Box(
                modifier = Modifier
                    .width(2.2.dp)
                    .height(h)
                    .clip(CircleShape)
                    .background(barColor),
            )
        }
    }
}

/**
 * Exact iOS icy-sky-blue circular transcription spinner (`DshDictationSpinner`, `38dp`).
 */
@Composable
internal fun DshDictationSpinner(
    isDark: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "dictation-spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = tween(820, easing = androidx.compose.animation.core.LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
        ),
        label = "dictation-spinner-angle",
    )
    val bg = if (isDark) accent.copy(alpha = 0.30f) else Color(0xFFB8E1FF)
    val strokeColor = if (isDark) Color.White.copy(alpha = 0.92f) else Color(0xFF0F172A).copy(alpha = 0.88f)
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(17.dp)) {
            drawArc(
                color = strokeColor,
                startAngle = angle,
                sweepAngle = 258f,
                useCenter = false,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = 1.8.dp.toPx(),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                ),
            )
        }
    }
}

/**
 * Exact iOS dual inline dictation controls (`[□ stop & transcribe] [↑ stop & auto-send]`).
 */
@Composable
internal fun DshInlineDictationControls(
    isDark: Boolean,
    accent: Color,
    onStopAndTranscribe: () -> Unit,
    onStopAndSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.075f))
                .clickable(onClick = onStopAndTranscribe)
                .semantics { contentDescription = "停止录音并转为文字" },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(12.5.dp)
                    .border(
                        width = 1.65.dp,
                        color = DswTheme.colors.labelPrimary.copy(alpha = 0.84f),
                        shape = RoundedCornerShape(3.5.dp),
                    ),
            )
        }
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (isDark) accent else Color(0xFF99AEFA))
                .clickable(onClick = onStopAndSend)
                .semantics { contentDescription = "停止录音并立即发送" },
            contentAlignment = Alignment.Center,
        ) {
            io.github.neoruaa.glasmio.icons.SfIcon(
                systemName = "arrow.up",
                contentDescription = null,
                size = 15.5.dp,
                tint = if (isDark) Color.White else Color(0xFF0F172A),
            )
        }
    }
}

/**
 * 1-tap inline dictation microphone trigger matching iOS `composerMicControl`.
 */
@Composable
internal fun HoldToSpeakMicButton(
    controller: NativeVoiceController,
    currentDraft: String,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val latestDraft by rememberUpdatedState(currentDraft)
    val latestRequestPerm by rememberUpdatedState(onRequestPermission)

    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable {
                if (!controller.hasRecordPermission()) {
                    latestRequestPerm()
                } else {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    controller.startListening(latestDraft)
                }
            }
            .semantics { contentDescription = "语音输入" },
        contentAlignment = Alignment.Center,
    ) {
        io.github.neoruaa.glasmio.icons.SfIcon(
            systemName = "mic",
            contentDescription = "语音输入",
            size = 18.dp,
            tint = DswTheme.colors.labelPrimary.copy(alpha = 0.82f),
        )
    }
}

/**
 * Floating Apple Liquid Glass Voice HUD directly above the composer capsule while
 * holding to speak or showing a brief voice tip/error notice.
 */
@Composable
internal fun NativeVoiceStatusBanner(
    controller: NativeVoiceController,
    modifier: Modifier = Modifier,
) {
    val visible = controller.isActive || !controller.notice.isNullOrBlank()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 } + scaleIn(tween(180), initialScale = 0.94f),
        exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 } + scaleOut(tween(160), targetScale = 0.94f),
    ) {
        val isCancel = controller.cancelling
        val accent = if (isCancel) DswTheme.colors.danger else DswTheme.colors.accent
        val isLight = DswTheme.colors.isLight
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            DswGlassSurface(
                tier = GlassTier.FLOATING,
                cornerRadius = 22.dp,
                tintOverride = if (isCancel) DswTheme.colors.danger.copy(alpha = if (isLight) 0.14f else 0.24f) else null,
            ) {
                if (controller.isActive) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        NativeVoiceWaveformBars(
                            level = controller.level,
                            active = controller.phase == NativeVoicePhase.LISTENING && !isCancel,
                            color = accent,
                        )
                        Column(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = when {
                                    isCancel -> "松开即可取消"
                                    controller.phase == NativeVoicePhase.TRANSCRIBING -> "正在转写文字…"
                                    controller.partialText.isNotBlank() -> controller.partialText
                                    else -> "正在聆听，请说话…"
                                },
                                color = if (isCancel) DswTheme.colors.danger else DswTheme.colors.labelPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (isCancel) "下滑可继续录入" else "松开完成转写 · 上滑取消",
                                color = DswTheme.colors.labelSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                    }
                } else {
                    val ctx = LocalContext.current
                    val svState by io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.state.collectAsState()
                    LaunchedEffect(Unit) {
                        io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.refreshState(ctx)
                    }
                    LaunchedEffect(svState) {
                        if (svState is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Installed && controller.needsSenseVoicePack) {
                            controller.clearNotice()
                        }
                    }
                    if (controller.needsSenseVoicePack && svState !is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Installed) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                val st = svState
                                Text(
                                    text = when (st) {
                                        is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Downloading ->
                                            "正在下载离线语音包 ${st.percent}% · ${st.mirrorLabel}"
                                        is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Failed ->
                                            "下载失败：${st.message}"
                                        else -> "需要下载离线语音识别包（SenseVoice · 228 MB）"
                                    },
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                )
                                Text(
                                    text = "免 Google 服务 · 免 API Key · 纯离线中英日韩粤",
                                    color = DswTheme.colors.labelSecondary,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                )
                            }
                            if (svState is io.github.hakunm.deepseekharness.voice.SenseVoiceInstallState.Downloading) {
                                Text(
                                    text = "取消",
                                    color = DswTheme.colors.danger,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.cancelDownload(ctx) }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            } else {
                                Text(
                                    text = "一键下载",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(DswTheme.colors.accent)
                                        .clickable { io.github.hakunm.deepseekharness.voice.SenseVoiceModelManager.startDownload(ctx) }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                )
                            }
                        }
                    } else {
                        Text(
                            text = controller.notice.orEmpty(),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            color = DswTheme.colors.labelPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                        )
                    }
                }
            }
        }
    }
}
