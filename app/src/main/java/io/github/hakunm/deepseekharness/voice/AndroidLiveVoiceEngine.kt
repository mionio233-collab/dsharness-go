package io.github.hakunm.deepseekharness.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import io.github.hakunm.deepseekharness.local.LocationPrivacyLevel
import io.github.hakunm.deepseekharness.local.AndroidToolProvider
import io.github.hakunm.deepseekharness.local.LocalTaskMode
import io.github.hakunm.deepseekharness.local.LocalTaskScope
import io.github.hakunm.deepseekharness.local.LocalToolCall
import io.github.hakunm.deepseekharness.local.toolsJson
import io.github.hakunm.deepseekharness.local.NativeCapabilitySettingsStore
import io.github.hakunm.deepseekharness.local.InvalidToolArguments
import io.github.hakunm.deepseekharness.local.UnsupportedToolCalling
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import io.github.hakunm.deepseekharness.local.LocalChatClient
import io.github.hakunm.deepseekharness.local.LocalMessage
import io.github.hakunm.deepseekharness.local.LocalProviderStore
import io.github.hakunm.deepseekharness.ui.LocalModeController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class LiveVoicePhase {
    LISTENING,
    THINKING,
    SPEAKING,
    MUTED,
    IDLE,
}

enum class LiveChimeKind {
    THINKING,
    CARD_READY,
    EXIT,
}

data class LiveVoiceTurn(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val fullText: String,
    val revealedLength: Int = fullText.length,
    val weatherCard: LiveWeatherCardSnapshot? = null,
    val places: List<PlaceCardItem> = emptyList(),
    val sources: List<LiveSourceChip> = emptyList(),
    val interrupted: Boolean = false,
) {
    val visibleText: String
        get() = fullText.take(revealedLength.coerceIn(0, fullText.length))

    internal fun continuedWith(spoken: String): LiveVoiceTurn {
        val separator = if (fullText.last().code < 128 && spoken.first().code < 128) " " else ""
        val combined = fullText + separator + spoken
        return copy(fullText = combined, revealedLength = combined.length)
    }
}

data class PendingVoiceApproval(val token: Long, val call: LocalToolCall)

/**
 * Full-duplex Gemini-parity Live Voice Engine on Android:
 * - Continuous SpeechRecognizer with smooth dB audio level metering
 * - Multilingual auto-detection (ZH/EN/JA/KO/ES/FR) used strictly on the wire (NO UI badge!)
 * - Fastest Flash Model Auto-Router across all configured providers with real TTFT tracking
 * - Clause-by-clause streaming TTS with Audio-Synced Text Reveal and zero duplicate playback
 * - 本机工具按权限调用，天气和地点卡随助手消息展示
 * - Subtle crystalline harmonic chimes via AudioTrack
 */
class AndroidLiveVoiceEngine(
    context: Context,
    private val local: LocalModeController,
    private val requestPermission: suspend (Array<String>) -> Unit,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val settingsStore = LiveVoiceSettingsStore.get(appContext)
    private var previousAudioMode: Int? = null
    private var communicationRoutingActive: Boolean = false
    private var activeAudioFocusRequest: AudioFocusRequest? = null
    private var audioDeviceCallbackRegistered: Boolean = false
    private var noisyReceiverRegistered: Boolean = false

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            mainHandler.post {
                if (!disposed) stopSpeakingOnly(markInterrupted = true)
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (communicationRoutingActive) refreshCommunicationOutputRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (communicationRoutingActive) refreshCommunicationOutputRoute()
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && !disposed) {
                mainHandler.post {
                    if (!disposed) stopSpeakingOnly(markInterrupted = true)
                }
            }
        }
    }

    private fun refreshCommunicationOutputRoute() {
        val am = audioManager ?: return
        runCatching {
            if (isHeadsetOrBluetoothConnected()) {
                if (Build.VERSION.SDK_INT >= 31) {
                    am.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = false
                }
            } else {
                if (Build.VERSION.SDK_INT >= 31) {
                    val speaker = am.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) am.setCommunicationDevice(speaker)
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = true
                }
            }
        }
    }

    private fun isHeadsetOrBluetoothConnected(): Boolean {
        val am = audioManager ?: return false
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
            dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= 31 && dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }

    private fun configureLiveAudioRouting() {
        val am = audioManager ?: return
        if (communicationRoutingActive) return
        runCatching {
            previousAudioMode = am.mode
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setOnAudioFocusChangeListener(audioFocusListener, mainHandler)
                .build()
            am.requestAudioFocus(focusReq)
            activeAudioFocusRequest = focusReq
            refreshCommunicationOutputRoute()
            if (!audioDeviceCallbackRegistered) {
                am.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
                audioDeviceCallbackRegistered = true
            }
            if (!noisyReceiverRegistered) {
                ContextCompat.registerReceiver(
                    appContext,
                    becomingNoisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                noisyReceiverRegistered = true
            }
            communicationRoutingActive = true
        }
    }

    private fun restoreLiveAudioRouting() {
        val am = audioManager ?: return
        if (noisyReceiverRegistered) {
            noisyReceiverRegistered = false
            runCatching { appContext.unregisterReceiver(becomingNoisyReceiver) }
        }
        if (audioDeviceCallbackRegistered) {
            audioDeviceCallbackRegistered = false
            runCatching { am.unregisterAudioDeviceCallback(audioDeviceCallback) }
        }
        activeAudioFocusRequest?.let { req ->
            activeAudioFocusRequest = null
            runCatching { am.abandonAudioFocusRequest(req) }
        }
        if (!communicationRoutingActive) return
        communicationRoutingActive = false
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            previousAudioMode?.let { am.mode = it }
            previousAudioMode = null
        }
    }
    private val providerStore = LocalProviderStore(appContext)
    private val chatClient = LocalChatClient()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var phase by mutableStateOf(LiveVoicePhase.IDLE)
        private set
    var isMuted by mutableStateOf(false)
        private set
    var liveTranscript by mutableStateOf("")
        private set
    var audioEnergy by mutableFloatStateOf(0.16f)
        private set
    var turns by mutableStateOf<List<LiveVoiceTurn>>(emptyList())
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var hintMessage by mutableStateOf<String?>(null)
        private set
    var activeRoute by mutableStateOf<LiveVoiceModelRouteCandidate?>(null)
        private set
    var usingOnDeviceSenseVoice by mutableStateOf(false)
        private set
    var needsSenseVoicePack by mutableStateOf(false)
        private set

    private val nativeStore = NativeCapabilitySettingsStore(appContext)
    private val nativeProvider = AndroidToolProvider(appContext)
    private var approvalSeq = 0L
    var pendingApproval by mutableStateOf<PendingVoiceApproval?>(null)
        private set
    var activeToolStatus by mutableStateOf<String?>(null)
        private set
    private var approval: CompletableDeferred<Boolean>? = null

    private suspend fun confirmTool(call: LocalToolCall): Boolean {
        val decision = CompletableDeferred<Boolean>()
        approval = decision
        resumeListeningJob?.cancel()
        clearMergeWindow()
        stopListeningOnly()
        val speaking = activeSpeakingTurnId
        val release = stopSpeakingOnly(markInterrupted = false)
        turns.lastOrNull { it.id == speaking }?.let { snapRevealTo(it.id, it.fullText.length) }
        phase = LiveVoicePhase.THINKING
        return try {
            release?.join()
            bargeInMonitorJob?.join()
            senseVoiceListenJob?.join()
            currentCoroutineContext().ensureActive()
            pendingApproval = PendingVoiceApproval(++approvalSeq, call)
            decision.await()
        } finally {
            if (approval === decision) {
                approval = null
                pendingApproval = null
            }
        }
    }

    fun resolveApproval(allow: Boolean, automatic: Boolean = false, token: Long? = pendingApproval?.token) {
        val current = pendingApproval ?: return
        if (token != null && current.token != token) return
        val decision = approval ?: return
        approval = null
        pendingApproval = null
        if (allow && automatic) local.promoteWorkspaceWriteToAuto()
        decision.complete(allow)
    }

    var autoReadReplies by mutableStateOf(true)
        private set

    fun toggleAutoRead() {
        autoReadReplies = !autoReadReplies
        if (autoReadReplies) return
        stopSpeakingOnly(markInterrupted = false)
        turns.lastOrNull { !it.isUser }?.let { snapRevealTo(it.id, it.fullText.length) }
        when {
            activeStreamJob?.isActive == true -> phase = LiveVoicePhase.THINKING
            isMuted -> {
                clearMergeWindow()
                phase = LiveVoicePhase.MUTED
            }
            else -> {
                watchTimeout?.cancel()
                resumeListening()
            }
        }
    }

    private var lastUser: LiveVoiceTurn? = null
    private var submittedMs = 0L
    private var startedMs: Long? = null
    private var interruptedInput = false
    private var watching = false
    @Volatile private var continuationGate: CompletableDeferred<Unit>? = null
    private var watchTimeout: Job? = null
    private var recognitionId = 0L
    private var speechTimeout: Job? = null
    private var usedTool = false
    private var audioStarted = false

    private fun clearMergeWindow() {
        lastUser = null
        watchTimeout?.cancel()
        if (watching) stopListeningOnly()
        releaseContinuation()
    }

    private fun releaseContinuation() {
        val gate = continuationGate
        continuationGate = null
        // 主线程放行等待者时可能立即追加新片段，先恢复被暂停的前缀。
        if (pausedSystemChunks.isNotEmpty() && !disposed && autoReadReplies && activeSpeakingTurnId != null && !audioStarted) {
            pausedSystemChunks.forEach {
                enqueueTtsChunk(it.turnId, it.text, it.endCharOffset, it.lang, flush = false, existingCompletion = it.completion)
            }
            pausedSystemChunks.clear()
        } else {
            discardPausedSystemChunks()
        }
        if (!disposed && !audioStarted) synchronized(playbackLock) {
            activeAudioTrack?.takeIf { it.playState == AudioTrack.PLAYSTATE_PAUSED }?.let { runCatching { it.play() } }
            resumePausedPlayer()
        }
        gate?.complete(Unit)
    }

    // 在主线程等待并提交工具或播放，避免起声回调插入检查与启动之间。
    private suspend fun awaitContinuation(gen: Long) {
        continuationGate?.await()
        currentCoroutineContext().ensureActive()
        if (gen != activeTurnGen || disposed) throw CancellationException("语音轮次已结束")
    }

    private fun cancelReply() {
        synchronized(playbackLock) { activeTurnGen++ }
        activeStreamJob?.cancel()
        activeStreamJob = null
        approval?.cancel()
        approval = null
        pendingApproval = null
        activeToolStatus = null
        stopSpeakingOnly(markInterrupted = true)
        val tail = turns.lastOrNull()
        if (tail != null && !tail.isUser && tail.fullText.isBlank() && tail.weatherCard == null && tail.places.isEmpty()) {
            turns = turns.dropLast(1)
        }
        clearMergeWindow()
    }

    private fun hasAudiblePlayback(): Boolean = audioStarted || synchronized(playbackLock) {
        (activeAudioTrack?.playbackHeadPosition ?: 0) > 0 || (activeMediaPlayer?.currentPosition ?: 0) > 0
    }

    private fun onVoiceStart(onset: Long) {
        if (startedMs != null) return
        startedMs = onset
        resumeListeningJob?.cancel()
        // 起声仅保留合并资格，等有效转写提交时再替换旧回复。
        if (watching) {
            watchTimeout?.cancel()
            var audible = hasAudiblePlayback()
            if (LiveVoiceEndpointPolicy.canMerge(submittedMs, onset, audible, usedTool)) {
                synchronized(playbackLock) {
                    runCatching { activeAudioTrack?.pause() }
                    runCatching {
                        activeMediaPlayer?.takeIf { it.isPlaying }?.let {
                            it.pause()
                            pausedPlayer = it
                        }
                    }
                    // 播放头可能在首次采样到暂停生效之间前进。
                    audible = hasAudiblePlayback()
                    if (!audible) continuationGate = CompletableDeferred()
                }
                if (!audible) pauseQueuedSystemTtsForContinuation()
            }
            if (continuationGate == null) {
                watching = false
                lastUser = null
                if (audible) {
                    interruptedInput = true
                    // 保留当前识别器，误起声时原播放仍可继续。
                    releaseContinuation()
                    audioBegan()
                }
            }
        }
        phase = LiveVoicePhase.LISTENING
    }

    private val collectingContinuation: Boolean
        get() = continuationGate != null || (watching && startedMs != null)

    private fun keepListeningAfterReply() {
        watching = false
        lastUser = null
        phase = LiveVoicePhase.LISTENING
    }

    private fun scheduleWatchTimeout(elapsed: Long = 0L) {
        watchTimeout = scope.launch {
            delay((LiveVoiceEndpointPolicy.MERGE_MS + 120L - elapsed).coerceAtLeast(40L))
            if (startedMs != null) return@launch
            if (activeStreamJob?.isActive != true && activeSpeakingTurnId == null && !isMuted) {
                keepListeningAfterReply()
            } else {
                clearMergeWindow()
            }
        }
    }

    private fun cancelFalseVoiceOnset() {
        if (startedMs == null) return
        startedMs = null
        interruptedInput = false
        releaseContinuation()
        if (watching) {
            val elapsed = SystemClock.elapsedRealtime() - submittedMs
            if (!usedTool && !audioStarted && elapsed < LiveVoiceEndpointPolicy.MERGE_MS) {
                scheduleWatchTimeout(elapsed)
                phase = if (activeStreamJob?.isActive == true) LiveVoicePhase.THINKING else LiveVoicePhase.LISTENING
                return
            }
            if (activeStreamJob?.isActive != true && activeSpeakingTurnId == null) {
                if (isMuted) {
                    clearMergeWindow()
                    phase = LiveVoicePhase.MUTED
                } else {
                    watchTimeout?.cancel()
                    keepListeningAfterReply()
                }
                return
            }
            clearMergeWindow()
        } else if (audioStarted || activeSpeakingTurnId != null || activeStreamJob?.isActive == true || isMuted) {
            stopListeningOnly()
        } else {
            phase = LiveVoicePhase.LISTENING
            return
        }
        when {
            audioStarted || activeSpeakingTurnId != null -> {
                phase = LiveVoicePhase.SPEAKING
                startBargeInMonitorIfEligible(activeTurnGen)
            }
            activeStreamJob?.isActive == true -> phase = LiveVoicePhase.THINKING
            isMuted -> phase = LiveVoicePhase.MUTED
            else -> scheduleResumeListening(120L)
        }
    }

    private fun discardRecognition() {
        startedMs = null
        interruptedInput = false
        liveTranscript = ""
        clearMergeWindow()
        when {
            audioStarted -> {
                phase = LiveVoicePhase.SPEAKING
                startBargeInMonitorIfEligible(activeTurnGen)
            }
            activeStreamJob?.isActive == true -> phase = LiveVoicePhase.THINKING
            isMuted -> phase = LiveVoicePhase.MUTED
            else -> {
                phase = LiveVoicePhase.IDLE
                scheduleResumeListening(220L)
            }
        }
    }

    private fun audioBegan() {
        if (continuationGate != null) return
        phase = LiveVoicePhase.SPEAKING
        if (audioStarted) return
        audioStarted = true
        discardPausedSystemChunks()
        clearMergeWindow()
        if (startedMs == null) startBargeInMonitorIfEligible(activeTurnGen)
    }

    private var speechRecognizer: SpeechRecognizer? = null
    private var senseVoiceListenJob: Job? = null
    private var recognizerListening = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var activeStreamJob: Job? = null
    private var resumeListeningJob: Job? = null
    private var revealJob: Job? = null
    private var speechPulseJob: Job? = null
    private var bargeInMonitorJob: Job? = null
    private val monitorLock = Any()
    @Volatile private var monitorRecorder: AudioRecord? = null
    @Volatile private var monitorStopped = true
    private var lastEnergyUiUpdateMs: Long = 0L
    private var speakingStartedAtMs: Long = 0L

    private fun updateAudioEnergy(target: Float, force: Boolean = false) {
        val clamped = target.coerceIn(0.08f, 1.0f)
        val now = SystemClock.elapsedRealtime()
        if (force || kotlin.math.abs(clamped - audioEnergy) >= 0.04f || (now - lastEnergyUiUpdateMs) >= 50L) {
            lastEnergyUiUpdateMs = now
            audioEnergy = clamped
        }
    }

    /**
     * Two-stage echo-proof acoustic barge-in monitor (100% iOS `NativeVoiceRecorder` parity):
     * - `TAP_ONLY`: never opens mic during playback.
     * - Non-duckable System TTS on loudspeaker WITHOUT SenseVoice: skips raw-RMS monitor to prevent guaranteed self-interruption.
     * - Stage 1 (Duckable `AudioTrack` / `MediaPlayer`): smooth soft-duck to 15% (-16.5 dB), wait 130 ms for Android DAC + room
     *   path to settle, compare post-duck median RMS vs pre-duck P70 (`LiveVoiceDuckRatioVerifier`).
     * - Stage 2 (SenseVoice Content Gate): whenever on-device SenseVoice is installed, decode the last ~0.9s snippet and verify
     *   with `LiveVoiceBargeInFilter` that the user spoke genuinely NEW words (not the assistant's own echo/laughter/sobbing!).
     */
    private fun startBargeInMonitorIfEligible(gen: Long) {
        val sensitivity = settingsStore.current.bargeInSensitivity
        if (approval != null || sensitivity == VoiceBargeInSensitivity.TAP_ONLY || isMuted || disposed || !hasRecordAudioPermission()) {
            stopBargeInMonitor()
            return
        }
        val senseVoiceInstalled = SenseVoiceModelManager.isInstalled(appContext)
        val hasHeadset = isHeadsetOrBluetoothConnected()
        val canSoftDuckNow = synchronized(playbackLock) { activeAudioTrack != null || activeMediaPlayer != null }
        // On loudspeaker with non-duckable Android system TTS and no SenseVoice content gate,
        // raw RMS energy cannot distinguish loudspeaker echo from human speech — skip to guarantee zero self-interruption.
        if (!canSoftDuckNow && !senseVoiceInstalled && !hasHeadset) {
            stopBargeInMonitor()
            return
        }
        if (bargeInMonitorJob?.isActive == true) return
        speakingStartedAtMs = SystemClock.elapsedRealtime()
        val previous = bargeInMonitorJob
        val listening = senseVoiceListenJob
        monitorStopped = false
        bargeInMonitorJob = scope.launch(Dispatchers.IO) {
            previous?.join()
            listening?.join()
            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(3200)
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            }.getOrNull() ?: return@launch
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder.release() }
                return@launch
            }
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = runCatching {
                        AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                    }.getOrNull()
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = runCatching {
                        NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                    }.getOrNull()
                }
                val context = currentCoroutineContext()
                synchronized(monitorLock) {
                    if (!context.isActive || monitorStopped) return@launch
                    recorder.startRecording()
                    monitorRecorder = recorder
                }
                val frame = ShortArray(640) // 40ms @ 16kHz
                val ringMaxFrames = 36 // 每帧 40 ms，插话最多回取 1.44 秒
                val pcmRing = ArrayDeque<FloatArray>(ringMaxFrames + 1)
                fun pushToRing(shorts: ShortArray, len: Int) {
                    val f = FloatArray(len) { shorts[it] / 32768f }
                    if (pcmRing.size >= ringMaxFrames) pcmRing.removeFirst()
                    pcmRing.addLast(f)
                }
                fun snapshotRecentPcm(maxFrames: Int = 24): FloatArray {
                    val list = pcmRing.toList().takeLast(maxFrames)
                    val total = list.sumOf { it.size }
                    val out = FloatArray(total)
                    var pos = 0
                    for (arr in list) {
                        arr.copyInto(out, pos)
                        pos += arr.size
                    }
                    return out
                }

                val isSensitive = sensitivity == VoiceBargeInSensitivity.SENSITIVE
                val baseFloor = if (isSensitive) 0.085f else 0.135f
                val requiredHits = if (isSensitive) 4 else 5
                var noiseFloor = 0.020f
                var consecutiveHits = 0
                val onsetRmsSamples = ArrayList<Float>(8)
                var echoRejectCooldownUntilMs = 0L

                while (currentCoroutineContext().isActive && !monitorStopped && !disposed &&
                    gen == activeTurnGen && !isMuted && phase == LiveVoicePhase.SPEAKING) {
                    val read = recorder.read(frame, 0, frame.size)
                    if (!context.isActive || monitorStopped) break
                    if (read <= 0) {
                        delay(20L)
                        continue
                    }
                    pushToRing(frame, read)
                    val nowMs = SystemClock.elapsedRealtime()
                    // 650 ms AEC convergence cooldown right after TTS onset + post-rejection cooldown
                    if (nowMs - speakingStartedAtMs < 650L || nowMs < echoRejectCooldownUntilMs) {
                        val r = PcmAudioTools.computeRmsEnergy(frame, 0, read)
                        noiseFloor = (noiseFloor * 0.88f + r * 0.12f).coerceIn(0.010f, 0.14f)
                        consecutiveHits = 0
                        onsetRmsSamples.clear()
                        continue
                    }

                    val rms = PcmAudioTools.computeRmsEnergy(frame, 0, read)
                    val dynamicThresh = maxOf(
                        baseFloor,
                        noiseFloor * if (isSensitive) 2.35f else 3.0f,
                    ).coerceAtMost(0.32f)

                    if (rms >= dynamicThresh) {
                        consecutiveHits++
                        onsetRmsSamples.add(rms)
                        if (consecutiveHits >= requiredHits) {
                            val canDuck = synchronized(playbackLock) { activeAudioTrack != null || activeMediaPlayer != null }
                            val sortedOnset = onsetRmsSamples.sorted()
                            val preRef = sortedOnset[(sortedOnset.size * 7 / 10).coerceIn(0, sortedOnset.lastIndex)]
                            var physicalPassed = true

                            if (canDuck && !hasHeadset) {
                                // Smooth 16ms soft-duck ramp to 15% (-16.5 dB)
                                rampActivePlaybackVolume(from = 1.0f, to = 0.15f)
                                // Wait 130ms for Android AudioTrack buffer + room reverb to actually decay at mic
                                val settleEnd = SystemClock.elapsedRealtime() + 130L
                                while (SystemClock.elapsedRealtime() < settleEnd &&
                                    !disposed && gen == activeTurnGen && phase == LiveVoicePhase.SPEAKING
                                ) {
                                    val r = recorder.read(frame, 0, frame.size)
                                    if (r > 0) pushToRing(frame, r)
                                }
                                val postSamples = ArrayList<Float>(4)
                                repeat(4) {
                                    if (!disposed && gen == activeTurnGen && phase == LiveVoicePhase.SPEAKING) {
                                        val r = recorder.read(frame, 0, frame.size)
                                        if (r > 0) {
                                            pushToRing(frame, r)
                                            postSamples.add(PcmAudioTools.computeRmsEnergy(frame, 0, r))
                                        }
                                    }
                                }
                                val postMedian = if (postSamples.isEmpty()) 0f else postSamples.sorted()[postSamples.size / 2]
                                physicalPassed = LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(
                                    preDuckRms = preRef,
                                    postDuckMedianRms = postMedian,
                                    noiseFloor = noiseFloor,
                                    sensitive = isSensitive,
                                )
                            }

                            if (!physicalPassed) {
                                // Confirmed loudspeaker echo: restore volume smoothly & apply echo cooldown
                                rampActivePlaybackVolume(from = 0.15f, to = 1.0f)
                                noiseFloor = (noiseFloor + 0.025f).coerceAtMost(0.18f)
                                runCatching { android.util.Log.d("DSH-LIVE", "降音后判为回声") }
                                echoRejectCooldownUntilMs = SystemClock.elapsedRealtime() + 550L
                                consecutiveHits = 0
                                onsetRmsSamples.clear()
                                continue
                            }

                            // Stage 2: SenseVoice Content Gate (rejects AI voice / laughter / non-duckable TTS echo!)
                            val assistantText = withContext(Dispatchers.Main.immediate) { activeEchoReference() }
                            var decodeFrames = 0
                            val contentConfirmed = if (senseVoiceInstalled) {
                                val snippet = snapshotRecentPcm(maxFrames = 24) // ~0.96s
                                val decode = scope.async(Dispatchers.Default) {
                                    OnDeviceSenseVoiceRecognizer.transcribe(appContext, snippet)?.text?.trim().orEmpty()
                                }
                                while (!decode.isCompleted && currentCoroutineContext().isActive && !monitorStopped &&
                                    !disposed && gen == activeTurnGen && phase == LiveVoicePhase.SPEAKING
                                ) {
                                    val count = recorder.read(frame, 0, frame.size)
                                    if (count > 0) {
                                        pushToRing(frame, count)
                                        decodeFrames++
                                    } else delay(20L)
                                }
                                val heard = decode.await()
                                LiveVoiceBargeInFilter.shouldTriggerBargeIn(heard, assistantText, playbackActive = true)
                            } else true

                            if (contentConfirmed) {
                                val initialAudio = if (senseVoiceInstalled) {
                                    snapshotRecentPcm(maxFrames = (18 + decodeFrames).coerceAtMost(ringMaxFrames))
                                } else null
                                withContext(Dispatchers.Main.immediate) {
                                    if (!disposed && gen == activeTurnGen && phase == LiveVoicePhase.SPEAKING) {
                                        runCatching { android.util.Log.d("DSH-LIVE", "确认插话") }
                                        bargeInAndListen(initialAudio, echoRefSnapshot = assistantText)
                                    }
                                }
                                break
                            } else {
                                if (canDuck) rampActivePlaybackVolume(from = 0.15f, to = 1.0f)
                                noiseFloor = (noiseFloor + 0.025f).coerceAtMost(0.18f)
                                runCatching { android.util.Log.d("DSH-LIVE", "插话内容判为回声") }
                                echoRejectCooldownUntilMs = SystemClock.elapsedRealtime() + 600L
                                consecutiveHits = 0
                                onsetRmsSamples.clear()
                            }
                        }
                    } else {
                        noiseFloor = (noiseFloor * 0.93f + rms * 0.07f).coerceIn(0.010f, 0.16f)
                        consecutiveHits = 0
                        onsetRmsSamples.clear()
                    }
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
            } finally {
                setActivePlaybackVolume(1.0f)
                runCatching { ns?.release() }
                runCatching { aec?.release() }
                synchronized(monitorLock) {
                    if (monitorRecorder === recorder) monitorRecorder = null
                    runCatching { recorder.stop() }
                }
                runCatching { recorder.release() }
            }
        }
    }

    private suspend fun rampActivePlaybackVolume(from: Float, to: Float) {
        for (step in 1..4) {
            val v = from + (to - from) * (step / 4f)
            setActivePlaybackVolume(v)
            if (step < 4) delay(4L)
        }
    }

    private fun stopBargeInMonitor() {
        monitorStopped = true
        bargeInMonitorJob?.cancel()
        synchronized(monitorLock) {
            runCatching { monitorRecorder?.stop() }
        }
    }

    private fun setActivePlaybackVolume(gain: Float) {
        val v = gain.coerceIn(0f, 1f)
        val (track, player) = synchronized(playbackLock) { activeAudioTrack to activeMediaPlayer }
        runCatching { track?.setVolume(v) }
        runCatching { player?.setVolume(v, v) }
    }

    private data class QueuedSystemChunk(
        val turnId: String, val endCharOffset: Int, val text: String, val lang: LiveDetectedLanguage,
        val completion: CompletableDeferred<Unit>? = null,
    )
    private val pausedSystemChunks = mutableListOf<QueuedSystemChunk>()
    private val systemChunks = ConcurrentHashMap<String, QueuedSystemChunk>()
    private val startedSystemUtteranceIds = ConcurrentHashMap.newKeySet<String>()
    private val systemUtteranceCompletions = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val pendingUtteranceIds = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private var activeSpeakingTurnId: String? = null
    private var streamFinishedForSpeaking = true
    private var activeTurnGen = 0L
    private var lastDetectedLanguage = LiveDetectedLanguage.ZH
    private var sessionReplyLanguageOverride: LiveDetectedLanguage? = null
    private var disposed = false

    private var echoGuardText = ""
    private var echoGuardUntilMs = 0L
    private var activePlayingChunkId: String? = null
    private var activePlayingChunkText = ""
    private var completedSpokenPrefix = ""

    private fun completedEchoReference(): String = completedSpokenPrefix.ifBlank {
        turns.lastOrNull { !it.isUser }?.let { it.visibleText.ifBlank { it.fullText } }.orEmpty()
    }.trim().takeLast(160)

    private fun activeEchoReference(): String = if (activePlayingChunkText.isNotEmpty()) {
        completedSpokenPrefix.takeLast(80) + activePlayingChunkText
    } else completedEchoReference()

    private fun clearPlayingChunk() {
        activePlayingChunkId = null
        activePlayingChunkText = ""
    }

    private fun completePlayingChunk(chunkId: String, text: String) {
        completedSpokenPrefix = (completedSpokenPrefix + text).takeLast(160)
        if (activePlayingChunkId == chunkId) clearPlayingChunk()
    }

    private fun recordPostPlaybackEchoGuard() {
        val finished = completedEchoReference()
        if (finished.isNotEmpty()) {
            echoGuardText = finished
            echoGuardUntilMs = System.currentTimeMillis() + 3_500L
        }
    }

    private fun finishPlayback() {
        if (audioStarted || completedSpokenPrefix.isNotBlank()) recordPostPlaybackEchoGuard()
        audioStarted = false
        stopBargeInMonitor()
        stopSpeakingPulse()
        activeSpeakingTurnId = null
        if (isMuted) phase = LiveVoicePhase.MUTED else scheduleResumeListening(450L)
    }

    // Unified gapless 24kHz PCM playback pipeline (On-Device Kokoro / ZipVoice + Cloud Expressive TTS)
    private sealed interface StreamedAudioPayload {
        data class RawPcm(val samples: ShortArray, val sampleRate: Int) : StreamedAudioPayload
        data class CloudAudio(val audio: ExpressiveTtsClient.SynthesizedAudio) : StreamedAudioPayload
    }

    private data class CloudChunkTask(
        val gen: Long,
        val turnId: String,
        val displayText: String,
        val endOffset: Int,
        val lang: LiveDetectedLanguage,
        val audioDeferred: Deferred<Result<StreamedAudioPayload>>,
    )
    private var cloudQueueChannel: Channel<CloudChunkTask>? = null
    private var cloudPlaybackJob: Job? = null
    private val playbackLock = Any()
    private var activeAudioTrack: AudioTrack? = null
    private var activeMediaPlayer: MediaPlayer? = null
    private var pausedPlayer: MediaPlayer? = null
    private val stopCloudFlag = AtomicBoolean(false)

    // 仅在 playbackLock 内恢复本轮因候选起声暂停的播放器。
    private fun resumePausedPlayer() {
        val player = pausedPlayer ?: return
        pausedPlayer = null
        if (player === activeMediaPlayer && !stopCloudFlag.get()) runCatching { player.start() }
    }

    init {
        refreshActiveRoute()
        seedRecentTurnsFromChat()
        tts = TextToSpeech(appContext) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        val id = utteranceId ?: return
                        mainHandler.post {
                            if (disposed) return@post
                            val chunk = systemChunks[id] ?: return@post
                            startedSystemUtteranceIds.add(id)
                            activePlayingChunkId = id
                            activePlayingChunkText = chunk.text
                            audioBegan()
                            startSpeakingPulse()
                            animateRevealTo(chunk.turnId, chunk.endCharOffset)
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        finishSystemUtterance(utteranceId ?: return, succeeded = true)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        finishSystemUtterance(utteranceId ?: return, succeeded = false)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        finishSystemUtterance(utteranceId ?: return, succeeded = false)
                    }
                })
            }
        }
    }

    private fun seedRecentTurnsFromChat() {
        val recent = local.messages
            .filter { (it.role == "user" || it.role == "assistant") && it.content.isNotBlank() }
            .takeLast(8)
            .map { msg ->
                val clean = msg.content.trim()
                LiveVoiceTurn(
                    isUser = msg.role == "user",
                    fullText = clean,
                    revealedLength = clean.length,
                    sources = if (msg.role == "assistant") LiveSourceExtractor.extractSources(clean) else emptyList(),
                )
            }
        turns = recent
    }

    fun refreshActiveRoute() {
        val providers = providerStore.load()
        activeRoute = LiveVoiceModelRouter.resolveRoute(
            providers = providers,
            activeProvider = local.provider,
            activeModelId = local.model,
            settings = settingsStore.current,
        )
    }

    fun startSession() {
        if (disposed) return
        configureLiveAudioRouting()
        refreshActiveRoute()
        errorMessage = null
        OnDeviceTtsPackManager.refreshAll(appContext)
        resolveEffectiveOnDeviceTts(settingsStore.current)?.let { engine ->
            OnDeviceNeuralTtsEngine.warmUpIfInstalled(appContext, engine)
        }
        if (!isMuted) {
            startListening()
        }
    }

    fun toggleMute() {
        if (isMuted) {
            isMuted = false
            errorMessage = null
            if (phase == LiveVoicePhase.MUTED || phase == LiveVoicePhase.IDLE) {
                startListening()
            }
        } else {
            isMuted = true
            clearMergeWindow()
            interruptedInput = false
            stopListeningOnly()
            if (phase == LiveVoicePhase.LISTENING || phase == LiveVoicePhase.IDLE) {
                phase = LiveVoicePhase.MUTED
            }
        }
    }

    /** Immediate user barge-in: records AI tail for echo stripping, stops active LLM + TTS, and opens mic cleanly. */
    fun bargeInAndListen(initialAudio: FloatArray? = null, echoRefSnapshot: String? = null) {
        if (approval != null) return
        val ref = echoRefSnapshot?.takeIf { it.isNotBlank() } ?: activeEchoReference()
        if ((audioStarted || !echoRefSnapshot.isNullOrBlank()) && ref.isNotEmpty()) {
            echoGuardText = ref
            echoGuardUntilMs = System.currentTimeMillis() + 8_000L
        } else if (System.currentTimeMillis() >= echoGuardUntilMs) {
            echoGuardText = ""
            echoGuardUntilMs = 0L
        }
        interruptedInput = true
        cancelReply()
        isMuted = false
        errorMessage = null
        startListening(initialAudio = initialAudio)
    }

    fun stopAll(playExitChime: Boolean = false) {
        interruptedInput = false
        cancelReply()
        resumeListeningJob?.cancel()
        revealJob?.cancel()
        stopBargeInMonitor()
        stopSpeakingPulse()
        stopListeningOnly()
        sessionReplyLanguageOverride = null
        if (playExitChime && settingsStore.current.playLiveChimes) {
            playChime(LiveChimeKind.EXIT)
        }
        restoreLiveAudioRouting()
        phase = LiveVoicePhase.IDLE
    }

    fun dispose() {
        disposed = true
        stopAll(playExitChime = false)
        restoreLiveAudioRouting()
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        OnDeviceSenseVoiceRecognizer.scheduleIdleUnload(afterMs = 60_000L)
        OnDeviceNeuralTtsEngine.scheduleIdleUnload(afterMs = 60_000L)
        scope.cancel()
    }

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun startListening(continuation: Boolean = false, initialAudio: FloatArray? = null) {
        if (disposed || isMuted || approval != null || continuationGate != null) return
        stopListeningOnly()
        watching = continuation
        val id = recognitionId
        resumeListeningJob?.cancel()
        if (!hasRecordAudioPermission()) {
            phase = LiveVoicePhase.IDLE
            needsSenseVoicePack = false
            hintMessage = "需要麦克风权限才能语音对话，也可点下方直接输入文字"
            return
        }

        // Priority 1 (100% iOS parity — zero Google services, zero API key!):
        // Pure on-device SenseVoice 5-language INT8 offline ASR + adaptive AudioRecord VAD.
        if (SenseVoiceModelManager.isInstalled(appContext)) {
            usingOnDeviceSenseVoice = true
            needsSenseVoicePack = false
            hintMessage = null
            errorMessage = null
            liveTranscript = ""
            startOnDeviceSenseVoiceListening(initialAudio)
            return
        }

        // Priority 2: System SpeechRecognizer (GMS / Pixel / Samsung devices with system ASR).
        usingOnDeviceSenseVoice = false
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            if (continuation) return
            phase = LiveVoicePhase.IDLE
            needsSenseVoicePack = true
            hintMessage = null
            SenseVoiceModelManager.refreshState(appContext)
            return
        }
        needsSenseVoicePack = false
        hintMessage = null
        errorMessage = null
        liveTranscript = ""

        mainHandler.post {
            if (id != recognitionId || disposed || isMuted || pendingApproval != null) return@post
            runCatching {
                speechRecognizer?.destroy()
                val rec = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = rec
                rec.setRecognitionListener(object : RecognitionListener {
                    private var reason = VoiceReason.recognition_final
                    private var lastVoiceMs = 0L
                    private var endpoint: Job? = null

                    private fun finish(text: String) {
                        if (id != recognitionId) return
                        endpoint?.cancel()
                        speechTimeout?.cancel()
                        speechTimeout = null
                        if (text.isBlank()) discardRecognition()
                        else submitUserUtterance(text, reason)
                    }

                    override fun onReadyForSpeech(params: Bundle?) {
                        if (id != recognitionId) return
                        if (!watching) phase = LiveVoicePhase.LISTENING
                    }

                    override fun onBeginningOfSpeech() {
                        if (id != recognitionId) return
                        endpoint?.cancel()
                        endpoint = null
                        lastVoiceMs = SystemClock.elapsedRealtime()
                        onVoiceStart(lastVoiceMs)
                        ensureSpeechTimeout()
                    }

                    private fun ensureSpeechTimeout() {
                        if (speechTimeout != null) return
                        speechTimeout = scope.launch {
                            delay(LiveVoiceEndpointPolicy.MAX_UTTERANCE_SECONDS * 1000L)
                            if (id == recognitionId && recognizerListening) {
                                endpoint?.cancel()
                                reason = VoiceReason.max_duration
                                rec.stopListening()
                            }
                        }
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        if (id != recognitionId) return
                        if (startedMs != null && rmsdB > 2f) {
                            lastVoiceMs = SystemClock.elapsedRealtime()
                            if (endpoint == null) scheduleEndpointCheck()
                        }
                        val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        updateAudioEnergy(0.16f + norm * 0.84f)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        if (id != recognitionId) return
                        endpoint?.cancel()
                        speechTimeout?.cancel()
                        speechTimeout = null
                        recognizerListening = false
                    }

                    override fun onError(error: Int) {
                        if (id != recognitionId) return
                        endpoint?.cancel()
                        speechTimeout?.cancel()
                        speechTimeout = null
                        recognizerListening = false
                        if (disposed || isMuted) return
                        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                            finish(liveTranscript.trim())
                            return
                        }
                        val wasWatching = watching
                        startedMs = null
                        interruptedInput = false
                        clearMergeWindow()
                        if (audioStarted) startBargeInMonitorIfEligible(activeTurnGen)
                        else if (!wasWatching || activeStreamJob?.isActive != true) {
                            phase = if (isMuted) LiveVoicePhase.MUTED else LiveVoicePhase.IDLE
                            hintMessage = if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                                "请授予麦克风权限以开启语音收音，或点下方直接输入"
                            else "语音识别服务暂不可用（代码 $error），点击下方中央可直接打字对话"
                        } else {
                            phase = LiveVoicePhase.THINKING
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (id != recognitionId) return
                        recognizerListening = false
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        finish(text.ifEmpty { liveTranscript.trim() })
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (id != recognitionId) return
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        if (partial.isEmpty() || partial == liveTranscript) return
                        lastVoiceMs = SystemClock.elapsedRealtime()
                        onVoiceStart(lastVoiceMs)
                        ensureSpeechTimeout()
                        liveTranscript = partial
                        scheduleEndpointCheck()
                    }

                    private fun scheduleEndpointCheck() {
                        endpoint?.cancel()
                        endpoint = scope.launch {
                            while (id == recognitionId && recognizerListening) {
                                val silence = LiveVoiceEndpointPolicy.effectiveSilenceMs(
                                    settingsStore.current.turnPace.silenceMs, liveTranscript, lastVoiceMs - (startedMs ?: lastVoiceMs),
                                )
                                val remaining = lastVoiceMs + silence - SystemClock.elapsedRealtime()
                                if (remaining <= 0) {
                                    speechTimeout?.cancel()
                                    speechTimeout = null
                                    reason = VoiceReason.silence
                                    rec.stopListening()
                                    break
                                }
                                delay(remaining)
                            }
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, maxOf(settingsStore.current.turnPace.silenceMs, 1200L))
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, settingsStore.current.turnPace.silenceMs)
                }
                rec.startListening(intent)
                recognizerListening = true
                if (!watching) phase = LiveVoicePhase.LISTENING
            }.onFailure {
                if (continuation) {
                    clearMergeWindow()
                    return@onFailure
                }
                phase = LiveVoicePhase.IDLE
                hintMessage = "语音识别初始化失败，点下方中央可直接打字实时语音对话"
            }
        }
    }

    private fun startOnDeviceSenseVoiceListening(initialAudio: FloatArray?) {
        OnDeviceSenseVoiceRecognizer.warmUpIfInstalled(appContext)
        val id = recognitionId
        senseVoiceListenJob = scope.launch {
            PcmMicrophoneHelper.runContinuousVadLoop(
                context = appContext,
                pace = settingsStore.current.turnPace,
                initialAudio = initialAudio,
                onReady = {
                    if (id == recognitionId && !watching) phase = LiveVoicePhase.LISTENING
                },
                onEnergy = { energy ->
                    if (id == recognitionId && !watching) updateAudioEnergy(0.14f + energy * 0.86f)
                },
                onSpeechStateChange = { speaking ->
                    if (id == recognitionId) {
                        if (speaking) onVoiceStart(SystemClock.elapsedRealtime() - 40L)
                        else cancelFalseVoiceOnset()
                        liveTranscript = if (speaking) "正在聆听你的声音…" else ""
                    }
                },
                onUtterance = { text, reason, duration ->
                    if (id == recognitionId) submitUserUtterance(text, reason, duration)
                },
                onError = { err ->
                    if (id == recognitionId) {
                        val wasWatching = watching
                        startedMs = null
                        interruptedInput = false
                        clearMergeWindow()
                        if (audioStarted) startBargeInMonitorIfEligible(activeTurnGen)
                        else if (!wasWatching || activeStreamJob?.isActive != true) {
                            phase = if (isMuted) LiveVoicePhase.MUTED else LiveVoicePhase.IDLE
                            hintMessage = err
                        } else {
                            phase = LiveVoicePhase.THINKING
                        }
                    }
                },
            )
        }
    }

    private fun stopListeningOnly() {
        recognitionId++
        speechTimeout?.cancel()
        speechTimeout = null
        startedMs = null
        watching = false
        recognizerListening = false
        senseVoiceListenJob?.cancel()
        liveTranscript = ""
        val rec = speechRecognizer
        speechRecognizer = null
        runCatching { rec?.cancel() }
        runCatching { rec?.destroy() }
    }

    private fun resumeListening() {
        if (watching) {
            // 未出声的回复完成后沿用正在收音的识别器，保留起声时间和合并资格。
            watching = false
            phase = LiveVoicePhase.LISTENING
        } else if (startedMs == null) startListening()
    }

    private fun scheduleResumeListening(delayMs: Long) {
        resumeListeningJob?.cancel()
        resumeListeningJob = scope.launch {
            delay(delayMs)
            if (!disposed && !isMuted && pendingApproval == null && activeStreamJob?.isActive != true && activeSpeakingTurnId == null) {
                resumeListening()
            }
        }
    }

    /** Submits either recognized voice transcript OR inline text prompt into the real-time pipeline. */
    fun submitUserUtterance(
        rawText: String, reason: VoiceReason? = null, durationMs: Long? = null,
    ) {
        if (disposed) return
        val now = SystemClock.elapsedRealtime()
        val fromVoice = reason != null
        val onset = if (fromVoice) startedMs else null
        startedMs = null
        val continuation = fromVoice && onset != null && lastUser != null &&
            LiveVoiceEndpointPolicy.canMerge(submittedMs, onset, audioStarted, usedTool)
        val interrupted = (fromVoice && interruptedInput) || phase == LiveVoicePhase.SPEAKING
        interruptedInput = false
        var text = rawText.trim()
        if (fromVoice && System.currentTimeMillis() < echoGuardUntilMs && echoGuardText.isNotEmpty()) {
            val guardRef = echoGuardText
            echoGuardUntilMs = 0L
            echoGuardText = ""
            fun dropEcho() {
                runCatching { android.util.Log.d("DSH-LIVE", "丢弃整句识别回声") }
                discardRecognition()
            }

            // 纯停和普通语句都先检查原句，纯停只按最近 80 字判断。
            val pureStop = LiveVoiceBargeInFilter.isPureStopCommand(text)
            if (LiveVoiceBargeInFilter.isLikelyAssistantEcho(text, guardRef)) return dropEcho()
            if (!pureStop) {
                text = LiveVoiceBargeInFilter.stripLeadingEcho(text, guardRef)
                if (text.isBlank()) return dropEcho()
                if (!LiveVoiceBargeInFilter.isPureStopCommand(text) &&
                    LiveVoiceBargeInFilter.isLikelyAssistantEcho(text, guardRef)
                ) return dropEcho()
            }
        }
        if (text.isBlank() || (reason != null && text.none { it.isLetterOrDigit() })) {
            discardRecognition()
            return
        }
        val stop = LiveVoiceBargeInFilter.isPureStopCommand(text)
        val spoken = LiveUtteranceSanitizer.recognizedInput(text, interrupted)
        val previous = lastUser?.takeIf { continuation && spoken == text }
        cancelReply()
        resumeListeningJob?.cancel()
        stopListeningOnly()
        errorMessage = null
        if (stop) {
            hintMessage = null
            if (!isMuted) startListening() else phase = LiveVoicePhase.MUTED
            return
        }
        val gen = activeTurnGen
        submittedMs = now
        usedTool = false
        val user = previous?.continuedWith(spoken) ?: LiveVoiceTurn(isUser = true, fullText = spoken)
        text = user.fullText
        if (previous != null) {
            turns = turns.takeWhile { it.id != previous.id }
        }
        turns = (turns + user).takeLast(24)
        lastUser = if (fromVoice) user else null

        val userSpokenLang = LiveDetectedLanguage.detectFromTranscript(text, lastDetectedLanguage.bcp47)
        lastDetectedLanguage = userSpokenLang
        val resolution = LiveReplyLanguageDirective.resolve(
            utterance = text,
            spokenLanguage = userSpokenLang,
            currentSessionOverride = sessionReplyLanguageOverride,
        )
        sessionReplyLanguageOverride = resolution.nextSessionOverride
        val replyLang = resolution.effectiveReplyLanguage

        phase = LiveVoicePhase.THINKING
        if (settingsStore.current.playLiveChimes) {
            playChime(LiveChimeKind.THINKING)
        }

        activeStreamJob = scope.launch {
            runFlashLlmTurn(gen, replyLang, resolution.isUserLocked, userSpokenLang)
        }
        if (fromVoice && !isMuted && activeStreamJob?.isActive == true && hasRecordAudioPermission()) {
            startListening(continuation = true)
            scheduleWatchTimeout()
        }
    }

    private suspend fun completeVoiceTurn(
        route: LiveVoiceModelRouteCandidate,
        history: List<LocalMessage>,
        assistantId: String,
        gen: Long,
        confirm: suspend (LocalToolCall) -> Boolean,
        onProgress: (String) -> Unit,
    ): String {
        val messages = history.toMutableList()
        val maps = !LivePlaceQueryDetector.isMapToolExplicitlyDisallowed(turns.last { it.isUser }.fullText)
        var calls = 0
        var prefix = ""
        var receivedText = false
        for (round in 0..4) {
            val settings = nativeStore.load()
            val allowed = LocalTaskScope.offered(LocalTaskMode.Smart, local.permission, toolProvider = true,
                phoneReady = false, placesReady = maps, settings = settings)
            val tools = nativeProvider.tools(settings, { card ->
                updateAssistantTurn(assistantId) {
                    if (settingsStore.current.playLiveChimes) playChime(LiveChimeKind.CARD_READY)
                    it.copy(weatherCard = card)
                }
            }, { places ->
                updateAssistantTurn(assistantId) {
                    if (places.isNotEmpty() && settingsStore.current.playLiveChimes) playChime(LiveChimeKind.CARD_READY)
                    it.copy(places = places)
                }
            }, allowNavigation = maps).filter { it.name in allowed }
            val schemas = tools.takeIf { round < 4 && calls < 8 && it.isNotEmpty() }?.toolsJson()
            val before = prefix
            suspend fun request(json: String?) = chatClient.completeWithTools(
                provider = route.provider, model = route.modelId, messages = messages,
                effort = "off", toolsJson = json, maxTokensOverride = 1024,
                onProgress = { partial ->
                    if (partial.content.isNotBlank()) {
                        receivedText = true
                        onProgress(before + partial.content)
                    }
                },
            ).getOrThrow()

            val result = try {
                request(schemas)
            } catch (failure: UnsupportedToolCalling) {
                if (schemas == null || receivedText) throw failure
                hintMessage = "当前服务不支持工具，本轮已切换为普通对话"
                return prefix + request(null).content
            }
            if (result.toolCalls.isEmpty()) return prefix + result.content
            check(schemas != null) { "本轮无法继续调用工具" }
            messages += result.assistant
            if (result.content.isNotBlank()) {
                receivedText = true
                prefix += result.content + "\n"
            }
            for (call in result.toolCalls) {
                awaitContinuation(gen)
                val tool = tools.firstOrNull { it.name == call.name }
                val output = when {
                    calls++ >= 8 -> "error: 已达到语音工具调用上限"
                    tool == null -> "error: 当前工具未开放"
                    else -> {
                        try {
                            local.executeNative(call, tool, confirm, requestPermission = { permissions ->
                                requestPermission(permissions)
                                if (Manifest.permission.ACCESS_COARSE_LOCATION in permissions) {
                                    hintMessage = locationPrompt(appContext, nativeStore.load().effectiveLocationPrivacy,
                                        true, lastDetectedLanguage)
                                }
                            }) {
                                usedTool = true
                                clearMergeWindow()
                                activeToolStatus = when (call.name) {
                                    "get_weather" -> "正在查询天气…"
                                    "search_places" -> "正在搜索地点…"
                                    "get_current_location" -> "正在获取位置…"
                                    "read_calendar_events" -> "正在读取日程…"
                                    "search_contacts" -> "正在查找联系人…"
                                    "get_device_status" -> "正在读取设备状态…"
                                    "read_clipboard", "write_clipboard" -> "正在访问剪贴板…"
                                    else -> "正在执行系统操作…"
                                }
                            }
                        } finally {
                            if (currentCoroutineContext().isActive) activeToolStatus = null
                        }
                    }
                }
                messages += LocalMessage("tool", output, toolCallId = call.id)
            }
        }
        error("已达到语音工具轮次上限")
    }

    private suspend fun runFlashLlmTurn(
        gen: Long,
        replyLang: LiveDetectedLanguage?,
        isUserLocked: Boolean,
        fallbackLang: LiveDetectedLanguage,
    ) {
        refreshActiveRoute()
        val route = activeRoute
        if (route == null) {
            errorMessage = "请先在「设置 → 本机 API 服务商」添加 API Key，即可自动路由最快 Flash 模型"
            phase = if (isMuted) LiveVoicePhase.MUTED else LiveVoicePhase.IDLE
            return
        }

        val settings = settingsStore.current
        val systemMsg = LocalMessage("system", settings.buildLiveVoiceSystemPrompt(replyLang, isUserLocked))
        val rawHistory = turns.takeLast(12).map { turn ->
            LocalMessage(if (turn.isUser) "user" else "assistant", turn.fullText)
        }.toMutableList()
        // Wire-only reinforcement (invisible in UI) so Chinese-heavy LLMs honor user's language lock ("我说中文你说英文")
        if (replyLang != null && rawHistory.isNotEmpty() && rawHistory.last().role == "user") {
            val last = rawHistory.last()
            rawHistory[rawHistory.lastIndex] = last.copy(
                content = "${last.content}\n\n${replyLang.wireLanguageHint(isUserLocked)}",
            )
        }
        val requestMessages = listOf(systemMsg) + rawHistory
        val ttsFallbackLang = replyLang ?: fallbackLang

        val assistantTurnId = UUID.randomUUID().toString()
        val effectiveOnDeviceTts = resolveEffectiveOnDeviceTts(settings)
        val useStreamPipeline = autoReadReplies && (effectiveOnDeviceTts != null || shouldUseCloudExpressive(settings))
        fun reading() = autoReadReplies && activeSpeakingTurnId == assistantTurnId
        val syncReveal = settings.syncTextWithSpeech && (ttsReady || useStreamPipeline)
        turns = (turns + LiveVoiceTurn(
            id = assistantTurnId,
            isUser = false,
            fullText = "",
            revealedLength = 0,
        )).takeLast(24)

        fun prepareSpeech() {
            clearPlayingChunk()
            completedSpokenPrefix = ""
            activeSpeakingTurnId = assistantTurnId.takeIf { autoReadReplies }
            streamFinishedForSpeaking = false
            if (useStreamPipeline && autoReadReplies) startCloudPlaybackLoop(gen, assistantTurnId)
        }
        prepareSpeech()

        var spokenCursor = 0
        var enqueuedAny = false
        val startedAt = SystemClock.elapsedRealtime()
        var recordedTtft = false
        val turnScope = CoroutineScope(currentCoroutineContext())
        var progressJob: Job? = null

        try {
            val result = completeVoiceTurn(route, requestMessages, assistantTurnId, gen, confirm = { call ->
                val allowed = confirmTool(call)
                currentCoroutineContext().ensureActive()
                if (gen == activeTurnGen && !disposed && autoReadReplies) prepareSpeech()
                allowed
            }) { partial ->
                val rawStreamClean = stripMarkdownPreservingCues(partial)
                val displayClean = LiveEmotionCue.stripCues(rawStreamClean)
                if (displayClean.isNotEmpty() && !recordedTtft) {
                    recordedTtft = true
                    val ttft = (SystemClock.elapsedRealtime() - startedAt).toInt()
                    mainHandler.post { settingsStore.recordTTFT(route.provider.id, route.modelId, ttft) }
                }
                if (displayClean.isNotEmpty()) {
                    // 增量回调携带完整前缀，续说期间只需保留最新的一份等待播报。
                    progressJob?.cancel()
                    progressJob = turnScope.launch {
                        awaitContinuation(gen)
                        updateAssistantTurn(assistantTurnId) { existing ->
                            existing.copy(
                                fullText = displayClean,
                                revealedLength = if (reading() && syncReveal) existing.revealedLength else displayClean.length,
                            )
                        }
                        if (!reading()) return@launch
                        val (chunks, nextCursor) = extractReadySpeechChunks(rawStreamClean, spokenCursor, flushAll = false)
                        if (chunks.isNotEmpty()) {
                            currentCoroutineContext().ensureActive()
                            spokenCursor = nextCursor
                            val spokenPrefixDisplayLen = LiveEmotionCue.stripCues(rawStreamClean.substring(0, spokenCursor)).length
                            chunks.forEachIndexed { idx, chunk ->
                                val cleanChunk = LiveEmotionCue.stripCues(chunk)
                                if (cleanChunk.isNotBlank()) {
                                    val firstEver = !enqueuedAny && idx == 0
                                    enqueuedAny = true
                                    val endPos = spokenPrefixDisplayLen.coerceAtMost(displayClean.length)
                                    val chunkLang = LiveDetectedLanguage.detectFromTranscript(cleanChunk, ttsFallbackLang.bcp47)
                                    if (useStreamPipeline) {
                                        enqueueStreamChunk(gen, assistantTurnId, chunk, cleanChunk, endPos, chunkLang, settings, effectiveOnDeviceTts)
                                    } else {
                                        enqueueTtsChunk(assistantTurnId, cleanChunk, endPos, chunkLang, flush = firstEver)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            progressJob?.cancel()
            awaitContinuation(gen)
            val finalRaw = stripMarkdownPreservingCues(result).ifBlank { result.trim() }
            val finalClean = LiveEmotionCue.stripCues(finalRaw)
            val sources = LiveSourceExtractor.extractSources(result)
            updateAssistantTurn(assistantTurnId) { existing ->
                existing.copy(
                    fullText = finalClean,
                    revealedLength = if (reading() && syncReveal) existing.revealedLength else finalClean.length,
                    sources = sources,
                )
            }
            if (!reading()) {
                streamFinishedForSpeaking = true
                if (!isMuted) resumeListening() else phase = LiveVoicePhase.MUTED
                return
            }
            val (tailChunks, _) = extractReadySpeechChunks(finalRaw, spokenCursor, flushAll = true)
            tailChunks.forEach { chunk ->
                val cleanChunk = LiveEmotionCue.stripCues(chunk)
                if (cleanChunk.isNotBlank()) {
                    val firstEver = !enqueuedAny
                    enqueuedAny = true
                    val chunkLang = LiveDetectedLanguage.detectFromTranscript(cleanChunk, ttsFallbackLang.bcp47)
                    if (useStreamPipeline) {
                        enqueueStreamChunk(gen, assistantTurnId, chunk, cleanChunk, finalClean.length, chunkLang, settings, effectiveOnDeviceTts)
                    } else {
                        awaitContinuation(gen)
                        enqueueTtsChunk(assistantTurnId, cleanChunk, finalClean.length, chunkLang, flush = firstEver)
                    }
                }
            }
            streamFinishedForSpeaking = true
            if (useStreamPipeline) {
                cloudQueueChannel?.close()
                if (!enqueuedAny) {
                    snapRevealTo(assistantTurnId, finalClean.length)
                    activeSpeakingTurnId = null
                    if (!isMuted) scheduleResumeListening(450L) else phase = LiveVoicePhase.MUTED
                }
            } else if (!enqueuedAny || !ttsReady || pendingUtteranceIds.isEmpty()) {
                snapRevealTo(assistantTurnId, finalClean.length)
                finishPlayback()
            }
        } catch (cancelled: CancellationException) {
            progressJob?.cancel()
            if (gen == activeTurnGen && !disposed) {
                if (collectingContinuation) stopSpeakingOnly(markInterrupted = true) else clearMergeWindow()
            }
            throw cancelled
        } catch (failure: Exception) {
            if (gen != activeTurnGen || disposed) return
            progressJob?.cancel()
            stopSpeakingOnly(markInterrupted = true)
            if (collectingContinuation) return
            val withinMergeWindow = watching && !usedTool && !audioStarted &&
                SystemClock.elapsedRealtime() - submittedMs < LiveVoiceEndpointPolicy.MERGE_MS
            if (!withinMergeWindow && failure !is InvalidToolArguments) clearMergeWindow()
            errorMessage = failure.message ?: "实时语音请求失败"
            phase = if (isMuted) LiveVoicePhase.MUTED else LiveVoicePhase.IDLE
        }
    }

    private fun resolveEffectiveOnDeviceTts(settings: LiveVoiceSettings): TtsEngineKind? {
        if (!settings.ttsEngine.isOnDevice) return null
        return when (settings.ttsEngine) {
            TtsEngineKind.ON_DEVICE_KOKORO ->
                if (OnDeviceTtsPackManager.isInstalled(appContext, OnDeviceTtsPackId.KOKORO_ZH_EN)) TtsEngineKind.ON_DEVICE_KOKORO else null
            TtsEngineKind.ON_DEVICE_ZIPVOICE -> {
                val hasRef = !settings.activeVoice.referenceAudioPath.isNullOrBlank() &&
                    File(settings.activeVoice.referenceAudioPath).isFile
                if (hasRef && OnDeviceTtsPackManager.isInstalled(appContext, OnDeviceTtsPackId.ZIPVOICE_ZH_EN)) {
                    TtsEngineKind.ON_DEVICE_ZIPVOICE
                } else if (OnDeviceTtsPackManager.isInstalled(appContext, OnDeviceTtsPackId.KOKORO_ZH_EN)) {
                    TtsEngineKind.ON_DEVICE_KOKORO
                } else null
            }
            else -> null
        }
    }

    private fun shouldUseCloudExpressive(settings: LiveVoiceSettings): Boolean {
        if (!settings.ttsEngine.isCloudOrSelfHosted || !settingsStore.isExpressiveTtsReady(settings)) return false
        val blockedUntil = cloudTtsBlockedUntil[settings.ttsEngine.name] ?: 0L
        return System.currentTimeMillis() >= blockedUntil
    }

    private fun startCloudPlaybackLoop(gen: Long, turnId: String) {
        stopCloudFlag.set(false)
        cloudPlaybackJob?.cancel()
        cloudQueueChannel?.close()
        val ch = Channel<CloudChunkTask>(Channel.UNLIMITED)
        cloudQueueChannel = ch
        cloudPlaybackJob = scope.launch(Dispatchers.IO) {
            var track: AudioTrack? = null
            var chunkSeq = 0L
            var trackSampleRate = 0
            try {
                for (task in ch) {
                    if (stopCloudFlag.get() || gen != activeTurnGen || disposed) break
                    val synthResult = task.audioDeferred.await()
                    if (stopCloudFlag.get() || gen != activeTurnGen || disposed) break

                    val chunkId = "stream-$gen-${++chunkSeq}"
                    val payload = synthResult.getOrNull()
                    if (payload is StreamedAudioPayload.RawPcm && payload.samples.isNotEmpty()) {
                        if (track == null || trackSampleRate != payload.sampleRate) {
                            track?.let { runCatching { it.stop(); it.release() } }
                            track = createStreamingTrack(payload.sampleRate, gen)
                            trackSampleRate = payload.sampleRate
                        }
                        writePcmGaplessly(track, payload.samples, payload.sampleRate, gen, task.turnId, task.endOffset, task.displayText, chunkId)
                        continue
                    }

                    val audio = (payload as? StreamedAudioPayload.CloudAudio)?.audio
                    if (audio != null && audio.isWav24k) {
                        val rawPcm = PcmAudioTools.parsePcm16MonoWav(audio.bytes, 24_000)
                        if (rawPcm != null && rawPcm.isNotEmpty()) {
                            val pcm = PcmAudioTools.trimSilenceAndFade(rawPcm, 24_000)
                            if (track == null || trackSampleRate != 24_000) {
                                track?.let { runCatching { it.stop(); it.release() } }
                                track = createStreamingTrack(24_000, gen)
                                trackSampleRate = 24_000
                            }
                            writePcmGaplessly(track, pcm, 24_000, gen, task.turnId, task.endOffset, task.displayText, chunkId)
                            continue
                        }
                    }

                    if (audio != null) {
                        // MP3 / non-24k WAV fallback via MediaPlayer
                        track?.let { runCatching { it.stop(); it.release() } }
                        synchronized(playbackLock) { if (activeAudioTrack === track) activeAudioTrack = null }
                        track = null; trackSampleRate = 0
                        playEncodedBytesSync(audio.bytes, gen, task.turnId, task.endOffset, task.displayText, chunkId)
                        continue
                    }

                    // Synthesis failure -> apply sticky cooldown for cloud engines and fall back seamlessly to system TTS!
                    val err = synthResult.exceptionOrNull()
                    if (err != null && err !is CancellationException) {
                        val engine = settingsStore.current.ttsEngine
                        if (engine.isCloudOrSelfHosted) {
                            val (blockSec, reason) = classifyCloudFailure(err)
                            cloudTtsBlockedUntil[engine.name] = System.currentTimeMillis() + blockSec * 1000L
                            withContext(Dispatchers.Main.immediate) {
                                if (gen == activeTurnGen && !disposed) {
                                    hintMessage = "${engine.shortLabelZh} $reason，已自动切回系统语音"
                                }
                            }
                        }
                        val fallbackDone = withContext(Dispatchers.Main.immediate) {
                            if (gen != activeTurnGen || disposed) return@withContext null
                            awaitContinuation(gen)
                            if (ttsReady) {
                                enqueueTtsChunk(task.turnId, task.displayText, task.endOffset, task.lang, flush = false)
                            } else {
                                snapRevealTo(task.turnId, task.endOffset)
                                null
                            }
                        }
                        fallbackDone?.await()
                    }
                }
            } finally {
                track?.let { t ->
                    try {
                        // 排空期间也可能起声，恢复后重新留足尾帧播放时间。
                        while (!stopCloudFlag.get() && gen == activeTurnGen && !disposed) {
                            if (continuationGate != null) {
                                withContext(Dispatchers.Main.immediate) { awaitContinuation(gen) }
                                synchronized(playbackLock) {
                                    if (activeAudioTrack === t && !stopCloudFlag.get() && gen == activeTurnGen &&
                                        continuationGate == null && t.playState == AudioTrack.PLAYSTATE_PAUSED
                                    ) runCatching { t.play() }
                                }
                            }
                            delay(140L)
                            if (continuationGate == null) break
                        }
                    } finally {
                        synchronized(playbackLock) { if (activeAudioTrack === t) activeAudioTrack = null }
                        runCatching { t.stop() }
                        runCatching { t.release() }
                    }
                }
                withContext(Dispatchers.Main.immediate) {
                    if (gen == activeTurnGen && !disposed && activeSpeakingTurnId == turnId &&
                        pendingUtteranceIds.isEmpty() && pausedSystemChunks.isEmpty()
                    ) {
                        finishPlayback()
                    }
                }
            }
        }
    }

    private fun enqueueStreamChunk(
        gen: Long,
        turnId: String,
        rawTextWithCues: String,
        displayText: String,
        endCharOffset: Int,
        lang: LiveDetectedLanguage,
        settings: LiveVoiceSettings,
        onDeviceEngine: TtsEngineKind?,
    ) {
        val voice = settings.activeVoice
        val synthesis = CoroutineScope(scope.coroutineContext + (cloudPlaybackJob ?: return))
        val deferred = if (onDeviceEngine != null) {
            synthesis.async(Dispatchers.IO) {
                OnDeviceNeuralTtsEngine.synthesize(
                    context = appContext,
                    engine = onDeviceEngine,
                    text = displayText,
                    voice = voice,
                    speed = settings.speechRate,
                ).map { pcm -> StreamedAudioPayload.RawPcm(pcm.samples, pcm.sampleRate) }
            }
        } else {
            val apiKey = settingsStore.loadTtsApiKey(settings.ttsEngine)
            val refBytes = voice.referenceAudioPath?.let { path ->
                runCatching { File(path).takeIf { it.isFile }?.readBytes() }.getOrNull()
            }
            val textForEngine = if (settings.ttsEngine == TtsEngineKind.FISH_AUDIO) rawTextWithCues else displayText
            synthesis.async(Dispatchers.IO) {
                runCatching {
                    val blocked = cloudTtsBlockedUntil[settings.ttsEngine.name] ?: 0L
                    if (System.currentTimeMillis() < blocked) {
                        throw ExpressiveTtsHttpException(402, "余额不足")
                    }
                    StreamedAudioPayload.CloudAudio(
                        ExpressiveTtsClient.synthesizeSpeech(
                            text = textForEngine,
                            voice = voice,
                            settings = settings,
                            apiKey = apiKey,
                            referenceAudioBytes = refBytes,
                            lowLatency = true,
                        ),
                    )
                }
            }
        }
        cloudQueueChannel?.trySend(CloudChunkTask(gen, turnId, displayText, endCharOffset, lang, deferred))
    }

    private fun createStreamingTrack(sampleRate: Int, gen: Long): AudioTrack? = runCatching {
        val sr = sampleRate.coerceIn(16_000, 48_000)
        val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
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
            .setBufferSizeInBytes((minBuf * 2).coerceAtLeast(8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build().apply {
                // 短片段可能在首帧播放前就已全部写入缓冲，按播放头回调确认出声。
                setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(track: AudioTrack) {
                        if (gen == activeTurnGen && synchronized(playbackLock) { activeAudioTrack === track }) audioBegan()
                    }
                    override fun onPeriodicNotification(track: AudioTrack) = Unit
                }, mainHandler)
                notificationMarkerPosition = 1
            }
    }.getOrNull()

    private suspend fun startPcmPlayback(track: AudioTrack, gen: Long) = withContext(Dispatchers.Main.immediate) {
        awaitContinuation(gen)
        synchronized(playbackLock) {
            if (activeAudioTrack !== track) {
                activeAudioTrack = track
                track.play()
            }
        }
    }

    private suspend fun writePcmGaplessly(
        track: AudioTrack?,
        pcm: ShortArray,
        sampleRate: Int,
        gen: Long,
        turnId: String,
        endOffset: Int,
        displayText: String,
        chunkId: String,
    ) {
        track ?: return
        val startOffset = withContext(Dispatchers.Main.immediate) {
            startPcmPlayback(track, gen)
            activePlayingChunkId = chunkId
            activePlayingChunkText = displayText
            turns.firstOrNull { it.id == turnId }?.revealedLength ?: 0
        }
        val chunkFrames = (sampleRate / 20).coerceAtLeast(800) // 50ms chunks for smooth real-time energy & word reveal
        var pos = 0
        while (pos < pcm.size && !stopCloudFlag.get() && gen == activeTurnGen && !disposed) {
            if (continuationGate != null) withContext(Dispatchers.Main.immediate) { awaitContinuation(gen) }
            if (track.playState == AudioTrack.PLAYSTATE_PAUSED) {
                synchronized(playbackLock) {
                    if (activeAudioTrack === track && !stopCloudFlag.get() && gen == activeTurnGen && continuationGate == null) {
                        runCatching { track.play() }
                    }
                }
                if (continuationGate != null) continue
            }
            val count = (pcm.size - pos).coerceAtMost(chunkFrames)
            val written = runCatching { track.write(pcm, pos, count, AudioTrack.WRITE_BLOCKING) }.getOrDefault(-1)
            if (written <= 0) break
            pos += written
            val energy = PcmAudioTools.computeRmsEnergy(pcm, (pos - written).coerceAtLeast(0), written)
            val pct = (pos.toDouble() / pcm.size.coerceAtLeast(1)).coerceIn(0.0, 1.0)
            val targetRev = startOffset + ((endOffset - startOffset) * (pct * 1.05).coerceAtMost(1.0)).toInt()
            withContext(Dispatchers.Main.immediate) {
                if (gen == activeTurnGen && !disposed) {
                    if (!audioStarted && track.playbackHeadPosition > 0) audioBegan()
                    updateAudioEnergy(energy)
                    if (settingsStore.current.syncTextWithSpeech) snapRevealTo(turnId, targetRev)
                }
            }
        }
        withContext(Dispatchers.Main.immediate) {
            if (gen == activeTurnGen && !disposed) {
                if (pos > 0) completePlayingChunk(chunkId, displayText)
                else if (activePlayingChunkId == chunkId) clearPlayingChunk()
                snapRevealTo(turnId, endOffset)
            }
        }
    }

    internal suspend fun playEncodedBytesSync(
        bytes: ByteArray,
        gen: Long,
        turnId: String,
        endOffset: Int,
        displayText: String = "",
        chunkId: String = "stream-$gen-${UUID.randomUUID()}",
    ) {
        val tmp = File(appContext.cacheDir, "live-tts-${UUID.randomUUID()}.mp3")
        var mp: MediaPlayer? = null
        try {
            tmp.writeBytes(bytes)
            val player = MediaPlayer()
            mp = player
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            player.setDataSource(tmp.absolutePath)
            player.prepare()
            withContext(Dispatchers.Main.immediate) {
                awaitContinuation(gen)
                synchronized(playbackLock) {
                    if (stopCloudFlag.get()) throw CancellationException()
                    activeMediaPlayer = player
                    activePlayingChunkId = chunkId
                    activePlayingChunkText = displayText
                    player.start()
                }
                var began = false
                while (!stopCloudFlag.get() && gen == activeTurnGen && !disposed) {
                    if (continuationGate != null) {
                        awaitContinuation(gen)
                        synchronized(playbackLock) { resumePausedPlayer() }
                    }
                    if (!player.isPlaying) break
                    if (!began && player.currentPosition > 0) {
                        began = true
                        audioBegan()
                        startSpeakingPulse()
                        animateRevealTo(turnId, endOffset)
                    }
                    delay(25L)
                }
                stopSpeakingPulse()
                if (gen == activeTurnGen && !disposed) {
                    completePlayingChunk(chunkId, displayText)
                    snapRevealTo(turnId, endOffset)
                }
            }
        } catch (_: Exception) {
        } finally {
            mp?.let { player ->
                synchronized(playbackLock) {
                    if (activeMediaPlayer === player) activeMediaPlayer = null
                    if (pausedPlayer === player) pausedPlayer = null
                }
                runCatching { if (player.isPlaying) player.stop() }
                runCatching { player.release() }
            }
            runCatching { tmp.delete() }
        }
    }

    private fun finishSystemUtterance(id: String, succeeded: Boolean) {
        mainHandler.post {
            val hadStarted = startedSystemUtteranceIds.remove(id)
            val chunk = systemChunks.remove(id)
            pendingUtteranceIds.remove(id)
            val completion = systemUtteranceCompletions.remove(id)
            try {
                if (disposed || chunk == null) return@post
                if (succeeded || hadStarted) {
                    completePlayingChunk(id, chunk.text)
                } else if (activePlayingChunkId == id) {
                    clearPlayingChunk()
                }
                snapRevealTo(chunk.turnId, chunk.endCharOffset)
                if (pendingUtteranceIds.isEmpty() && pausedSystemChunks.isEmpty() &&
                    streamFinishedForSpeaking && cloudPlaybackJob?.isActive != true
                ) {
                    finishPlayback()
                }
            } finally {
                completion?.complete(Unit)
            }
        }
    }

    private fun clearSystemQueue() {
        pendingUtteranceIds.clear()
        systemChunks.clear()
        startedSystemUtteranceIds.clear()
        systemUtteranceCompletions.values.forEach { it.complete(Unit) }
        systemUtteranceCompletions.clear()
    }

    private fun discardPausedSystemChunks() {
        pausedSystemChunks.forEach { it.completion?.complete(Unit) }
        pausedSystemChunks.clear()
    }

    private fun pauseQueuedSystemTtsForContinuation() {
        if (audioStarted || pendingUtteranceIds.isEmpty()) return
        // 回退播放仍在等待原片段，先取走完成信号，避免清队列时提前放行下一段。
        pendingUtteranceIds.mapNotNullTo(pausedSystemChunks) { id ->
            val chunk = systemChunks[id] ?: return@mapNotNullTo null
            if (activePlayingChunkId == id) clearPlayingChunk()
            chunk.copy(completion = systemUtteranceCompletions.remove(id))
        }
        clearSystemQueue()
        runCatching { tts?.stop() }
    }

    private fun enqueueTtsChunk(
        turnId: String,
        chunk: String,
        endCharOffset: Int,
        lang: LiveDetectedLanguage,
        flush: Boolean,
        existingCompletion: CompletableDeferred<Unit>? = null,
    ): CompletableDeferred<Unit>? {
        val engine = tts
        val cleanChunk = LiveEmotionCue.stripCues(chunk)
        if (engine == null || !ttsReady || cleanChunk.isBlank()) {
            existingCompletion?.complete(Unit)
            return null
        }
        val settings = settingsStore.current
        val voice = settings.activeVoice
        val utteranceId = "live-${UUID.randomUUID().toString().take(8)}"
        systemChunks[utteranceId] = QueuedSystemChunk(turnId, endCharOffset, cleanChunk, lang)
        pendingUtteranceIds.add(utteranceId)
        val effectiveLang = if (cleanChunk.trim().length >= 3) {
            LiveDetectedLanguage.detectFromTranscript(cleanChunk, lang.bcp47)
        } else lang
        val status = runCatching {
            engine.language = effectiveLang.ttsLocale
            engine.setPitch(voice.pitch.coerceIn(0.65f, 1.4f))
            engine.setSpeechRate((settings.speechRate * voice.rateMultiplier).coerceIn(0.6f, 1.85f))
            if (activePlayingChunkText.isEmpty()) {
                activePlayingChunkId = utteranceId
                activePlayingChunkText = cleanChunk
            }
            engine.speak(cleanChunk, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (status == TextToSpeech.ERROR) {
            if (activePlayingChunkId == utteranceId) clearPlayingChunk()
            pendingUtteranceIds.remove(utteranceId)
            systemChunks.remove(utteranceId)
            snapRevealTo(turnId, endCharOffset)
            existingCompletion?.complete(Unit)
            return null
        }
        val done = existingCompletion ?: CompletableDeferred<Unit>()
        systemUtteranceCompletions[utteranceId] = done
        return done
    }

    private fun stopSpeakingOnly(markInterrupted: Boolean): Job? {
        val currentTurnId = activeSpeakingTurnId
        stopBargeInMonitor()
        stopCloudFlag.set(true)
        OnDeviceNeuralTtsEngine.cancelCurrentSynthesis()
        cloudQueueChannel?.close()
        cloudQueueChannel = null
        cloudPlaybackJob?.cancel()
        cloudPlaybackJob = null
        val (trackToRelease, playerToRelease) = synchronized(playbackLock) {
            val t = activeAudioTrack
            val p = activeMediaPlayer
            activeAudioTrack = null
            activeMediaPlayer = null
            pausedPlayer = null
            t to p
        }
        val release = if (trackToRelease != null || playerToRelease != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { trackToRelease?.pause(); trackToRelease?.flush(); trackToRelease?.stop(); trackToRelease?.release() }
                runCatching { playerToRelease?.stop(); playerToRelease?.release() }
            }
        } else null
        revealJob?.cancel()
        stopSpeakingPulse()
        audioStarted = false
        clearPlayingChunk()
        completedSpokenPrefix = ""
        discardPausedSystemChunks()
        clearSystemQueue()
        streamFinishedForSpeaking = true
        activeSpeakingTurnId = null
        runCatching { tts?.stop() }
        if (markInterrupted && currentTurnId != null) {
            updateAssistantTurn(currentTurnId) { existing ->
                existing.copy(interrupted = true)
            }
        }
        return release
    }

    private fun animateRevealTo(turnId: String, targetEnd: Int) {
        if (!settingsStore.current.syncTextWithSpeech) {
            snapRevealTo(turnId, targetEnd)
            return
        }
        revealJob?.cancel()
        revealJob = scope.launch {
            while (!disposed) {
                val cur = turns.firstOrNull { it.id == turnId } ?: break
                val goal = targetEnd.coerceAtMost(cur.fullText.length)
                if (cur.revealedLength >= goal) break
                val step = ((goal - cur.revealedLength) / 10).coerceIn(1, 4)
                snapRevealTo(turnId, (cur.revealedLength + step).coerceAtMost(goal))
                delay(42L)
            }
        }
    }

    private fun snapRevealTo(turnId: String, targetEnd: Int) {
        updateAssistantTurn(turnId) { existing ->
            existing.copy(revealedLength = targetEnd.coerceIn(existing.revealedLength, existing.fullText.length))
        }
    }

    private fun updateAssistantTurn(turnId: String, transform: (LiveVoiceTurn) -> LiveVoiceTurn) {
        turns = turns.map { if (it.id == turnId) transform(it) else it }
    }

    private fun startSpeakingPulse() {
        if (speechPulseJob?.isActive == true) return
        speechPulseJob = scope.launch {
            var tick = 0
            while (!disposed && phase == LiveVoicePhase.SPEAKING) {
                updateAudioEnergy(0.36f + (0.34f * kotlin.math.abs(sin(tick * 0.42))).toFloat())
                tick++
                delay(65L)
            }
        }
    }

    private fun stopSpeakingPulse() {
        speechPulseJob?.cancel()
        speechPulseJob = null
        updateAudioEnergy(0.16f, force = true)
    }

    /** Synthesizes a whisper-soft crystalline harmonic sine chime asynchronously on IO thread. */
    private fun playChime(kind: LiveChimeKind) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val sampleRate = 24_000
                val freqs = when (kind) {
                    LiveChimeKind.THINKING -> doubleArrayOf(587.33, 880.0)
                    LiveChimeKind.CARD_READY -> doubleArrayOf(659.25, 987.77, 1318.51)
                    LiveChimeKind.EXIT -> doubleArrayOf(659.25, 440.0)
                }
                val durationSec = if (kind == LiveChimeKind.CARD_READY) 0.24 else 0.16
                val samplesCount = (sampleRate * durationSec).toInt()
                val pcm = ShortArray(samplesCount)
                for (i in 0 until samplesCount) {
                    val t = i.toDouble() / sampleRate
                    val attack = (t / 0.012).coerceAtMost(1.0)
                    val decay = exp(-t * 14.0)
                    var mix = 0.0
                    freqs.forEachIndexed { idx, f ->
                        val offsetT = (t - idx * 0.035).coerceAtLeast(0.0)
                        if (t >= idx * 0.035) {
                            mix += sin(2.0 * PI * f * offsetT) / freqs.size
                        }
                    }
                    pcm[i] = (mix * attack * decay * 0.16 * Short.MAX_VALUE).toInt().toShort()
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                delay((durationSec * 1000).toLong() + 80L)
                track.release()
            }
        }
    }

    companion object {
        private val cloudTtsBlockedUntil = ConcurrentHashMap<String, Long>()
        private val hardSentenceBoundaries = setOf('。', '！', '？', '!', '?', '\n')
        private val softClauseBoundaries = setOf('，', '；', ',', ';')

        internal fun locationPrompt(
            context: Context,
            privacy: LocationPrivacyLevel,
            needsDeviceLocation: Boolean,
            language: LiveDetectedLanguage,
        ): String? {
            if (!needsDeviceLocation || privacy == LocationPrivacyLevel.OFF ||
                AndroidLivePlaceService.hasLocationPermission(context, privacy)) return null
            if (privacy == LocationPrivacyLevel.CITY) return when (language) {
                LiveDetectedLanguage.ZH -> "请允许大致位置权限，或直接说出城市或地区名称。"
                LiveDetectedLanguage.EN -> "Please allow approximate location or tell me the city or area."
                LiveDetectedLanguage.JA -> "おおよその位置情報を許可するか、都市名や地域名を教えてください。"
                LiveDetectedLanguage.KO -> "대략적인 위치를 허용하거나 도시나 지역 이름을 알려 주세요."
                LiveDetectedLanguage.ES -> "Permite la ubicación aproximada o dime la ciudad o zona."
                LiveDetectedLanguage.FR -> "Autorisez la position approximative ou indiquez la ville ou le quartier."
            }
            return when (language) {
                LiveDetectedLanguage.ZH -> "请在系统设置中允许精确位置权限，或直接说出城市或地区名称。"
                LiveDetectedLanguage.EN -> "Please allow precise location in Settings or tell me the city or area."
                LiveDetectedLanguage.JA -> "設定で正確な位置情報を許可するか、都市名や地域名を教えてください。"
                LiveDetectedLanguage.KO -> "설정에서 정확한 위치를 허용하거나 도시나 지역 이름을 알려 주세요."
                LiveDetectedLanguage.ES -> "Permite la ubicación precisa en Ajustes o dime la ciudad o zona."
                LiveDetectedLanguage.FR -> "Autorisez la position précise dans les réglages ou indiquez la ville ou le quartier."
            }
        }

        internal fun clearCloudBlock(engine: TtsEngineKind) {
            cloudTtsBlockedUntil.remove(engine.name)
        }

        private fun classifyCloudFailure(err: Throwable): Pair<Long, String> {
            if (err is ExpressiveTtsHttpException) {
                when (err.statusCode) {
                    402, 1008 -> return 1800L to "余额不足"
                    401, 403, 1004 -> return 1800L to "鉴权失败"
                }
            }
            val desc = (err.message ?: "").lowercase(Locale.ROOT)
            if (desc.contains("balance") || desc.contains("insufficient") || desc.contains("credit") || desc.contains("quota") || desc.contains("payment")) {
                return 1800L to "余额不足"
            }
            return 25L to "暂时不可用"
        }

        internal fun stripMarkdownPreservingCues(raw: String): String = raw
            .replace(Regex("```[\\s\\S]*?```"), "")
            .replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), "")
            .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
            .replace(Regex("(?m)^#{1,6}\\s+"), "")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .replace(Regex("\\s+"), " ")
            .trim()

        internal fun stripMarkdownForSpeech(raw: String): String =
            LiveEmotionCue.stripCues(stripMarkdownPreservingCues(raw))

        private fun isCjk(ch: Char): Boolean {
            val c = ch.code
            return c in 0x4E00..0x9FFF || c in 0x3400..0x4DBF || c in 0x3040..0x30FF || c in 0xAC00..0xD7AF
        }

        private fun speechUnits(slice: String): Int {
            var units = 0
            var depth = 0
            for (ch in slice) {
                if (ch == '[') { depth++; continue }
                if (ch == ']') { depth = (depth - 1).coerceAtLeast(0); continue }
                if (depth > 0 || ch.isWhitespace()) continue
                units += if (isCjk(ch)) 2 else if (ch.isLetterOrDigit()) 1 else 0
            }
            return units
        }

        private fun hasSpeakableContent(slice: String): Boolean {
            var depth = 0
            for (ch in slice) {
                if (ch == '[') { depth++; continue }
                if (ch == ']') { depth = (depth - 1).coerceAtLeast(0); continue }
                if (depth > 0) continue
                if (ch.isLetterOrDigit() || isCjk(ch)) return true
            }
            return false
        }

        /**
         * Bracket-aware low-latency sentence chunker (100% iOS parity):
         * - Never splits inside `[aggrieved, holding back tears]` emotion cues
         * - Flushes the very first clause early (~6 CJK chars) for low TTFA
         * - Merges short follow-up sentences (~12 CJK chars) for smoother prosody & fewer clip joins
         */
        internal fun extractReadySpeechChunks(
            fullText: String,
            cursor: Int,
            flushAll: Boolean,
        ): Pair<List<String>, Int> {
            if (cursor >= fullText.length) return emptyList<String>() to cursor
            val chunks = mutableListOf<String>()
            var pos = cursor
            var isFirst = (cursor == 0)
            while (pos < fullText.length) {
                val remaining = fullText.substring(pos)
                var depth = 0
                var cutIdx = -1
                for (i in remaining.indices) {
                    val ch = remaining[i]
                    if (ch == '[') { depth++; continue }
                    if (ch == ']') { depth = (depth - 1).coerceAtLeast(0); continue }
                    if (depth > 0) continue

                    val isPeriod = ch == '.' &&
                        !(i > 0 && remaining[i - 1].isDigit() && i + 1 < remaining.length && remaining[i + 1].isDigit()) &&
                        (i + 1 == remaining.length && flushAll || (i + 1 < remaining.length && (remaining[i + 1].isWhitespace() || isCjk(remaining[i + 1]))))
                    val isHard = (ch in hardSentenceBoundaries) || isPeriod
                    val isSoft = !isHard && (ch in softClauseBoundaries)
                    if (isHard || isSoft) {
                        val slice = remaining.substring(0, i + 1).trim()
                        val units = speechUnits(slice)
                        val emit = when {
                            isHard -> hasSpeakableContent(slice) && (isFirst || units >= 24)
                            isFirst -> units >= 12
                            else -> units >= 56
                        }
                        if (emit) {
                            cutIdx = i + 1
                            break
                        }
                    }
                }
                if (cutIdx > 0) {
                    val piece = remaining.substring(0, cutIdx).trim()
                    if (piece.isNotEmpty()) chunks += piece
                    pos += cutIdx
                    isFirst = false
                } else if (flushAll) {
                    val tail = remaining.trim()
                    if (tail.isNotEmpty() && hasSpeakableContent(tail)) chunks += tail
                    pos = fullText.length
                } else {
                    break
                }
            }
            return chunks to pos
        }
    }
}
