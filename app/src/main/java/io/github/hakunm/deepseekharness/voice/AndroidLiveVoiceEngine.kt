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
}

/**
 * Full-duplex Gemini-parity Live Voice Engine on Android:
 * - Continuous SpeechRecognizer with smooth dB audio level metering
 * - Multilingual auto-detection (ZH/EN/JA/KO/ES/FR) used strictly on the wire (NO UI badge!)
 * - Fastest Flash Model Auto-Router across all configured providers with real TTFT tracking
 * - Clause-by-clause streaming TTS with Audio-Synced Text Reveal and zero duplicate playback
 * - Native Live Weather Card fast-path (Open-Meteo + Chinese city normalization)
 * - Subtle crystalline harmonic chimes via AudioTrack
 */
class AndroidLiveVoiceEngine(
    context: Context,
    private val local: LocalModeController,
    private val requestCoarseLocation: () -> Unit,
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
        if (sensitivity == VoiceBargeInSensitivity.TAP_ONLY || isMuted || disposed || !hasRecordAudioPermission()) {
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
        bargeInMonitorJob = scope.launch(Dispatchers.IO) {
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
                recorder.startRecording()
                val frame = ShortArray(640) // 40ms @ 16kHz
                val ringMaxFrames = 30 // 1.2s rolling buffer for SenseVoice content verification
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

                while (!disposed && gen == activeTurnGen && !isMuted && phase == LiveVoicePhase.SPEAKING) {
                    val read = recorder.read(frame, 0, frame.size)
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
                                echoRejectCooldownUntilMs = SystemClock.elapsedRealtime() + 550L
                                consecutiveHits = 0
                                onsetRmsSamples.clear()
                                continue
                            }

                            // Stage 2: SenseVoice Content Gate (rejects AI voice / laughter / non-duckable TTS echo!)
                            var contentConfirmed = true
                            if (senseVoiceInstalled) {
                                val snippet = snapshotRecentPcm(maxFrames = 24) // ~0.96s
                                val assistantText = withContext(Dispatchers.Main.immediate) {
                                    turns.lastOrNull { !it.isUser }?.fullText.orEmpty()
                                }
                                val heard = OnDeviceSenseVoiceRecognizer.transcribe(appContext, snippet)
                                    ?.text?.trim().orEmpty()
                                val newWords = LiveVoiceBargeInFilter.stripLeadingEcho(heard, assistantText)
                                contentConfirmed = newWords.isNotEmpty() &&
                                    LiveVoiceBargeInFilter.shouldTriggerBargeIn(newWords, assistantText)
                            }

                            if (contentConfirmed) {
                                withContext(Dispatchers.Main.immediate) {
                                    if (!disposed && gen == activeTurnGen && phase == LiveVoicePhase.SPEAKING) {
                                        bargeInAndListen()
                                    }
                                }
                                break
                            } else {
                                if (canDuck) rampActivePlaybackVolume(from = 0.15f, to = 1.0f)
                                noiseFloor = (noiseFloor + 0.025f).coerceAtMost(0.18f)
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
                runCatching { recorder.stop() }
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
        bargeInMonitorJob?.cancel()
        bargeInMonitorJob = null
    }

    private fun setActivePlaybackVolume(gain: Float) {
        val v = gain.coerceIn(0f, 1f)
        val (track, player) = synchronized(playbackLock) { activeAudioTrack to activeMediaPlayer }
        runCatching { track?.setVolume(v) }
        runCatching { player?.setVolume(v, v) }
    }

    private val chunkEndOffsetByUtterance = ConcurrentHashMap<String, Pair<String, Int>>()
    private val pendingUtteranceIds = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private var activeSpeakingTurnId: String? = null
    private var streamFinishedForSpeaking = true
    private var activeTurnGen = 0L
    private var lastDetectedLanguage = LiveDetectedLanguage.ZH
    private var sessionReplyLanguageOverride: LiveDetectedLanguage? = null
    private var disposed = false

    // Barge-in leading-echo guard (mirrors iOS LiveVoiceExperienceView echoGuardText / echoGuardUntil)
    private var echoGuardText: String = ""
    private var echoGuardUntilMs: Long = 0L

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
    private val stopCloudFlag = AtomicBoolean(false)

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
                            phase = LiveVoicePhase.SPEAKING
                            startSpeakingPulse()
                            startBargeInMonitorIfEligible(activeTurnGen)
                            chunkEndOffsetByUtterance[id]?.let { (turnId, targetEnd) ->
                                animateRevealTo(turnId, targetEnd)
                            }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        val id = utteranceId ?: return
                        mainHandler.post {
                            if (disposed) return@post
                            chunkEndOffsetByUtterance.remove(id)?.let { (turnId, targetEnd) ->
                                snapRevealTo(turnId, targetEnd)
                            }
                            pendingUtteranceIds.remove(id)
                            if (pendingUtteranceIds.isEmpty() && streamFinishedForSpeaking) {
                                stopBargeInMonitor()
                                stopSpeakingPulse()
                                activeSpeakingTurnId = null
                                if (!isMuted && activeStreamJob?.isActive != true) {
                                    scheduleResumeListening(420L)
                                } else if (isMuted) {
                                    phase = LiveVoicePhase.MUTED
                                }
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        onDone(utteranceId)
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
            stopListeningOnly()
            if (phase == LiveVoicePhase.LISTENING || phase == LiveVoicePhase.IDLE) {
                phase = LiveVoicePhase.MUTED
            }
        }
    }

    /** Immediate user barge-in: records AI tail for echo stripping, stops active LLM + TTS, and opens mic cleanly. */
    fun bargeInAndListen() {
        val spokenSoFar = turns.lastOrNull { !it.isUser }?.visibleText?.trim().orEmpty()
        if (spokenSoFar.isNotEmpty()) {
            echoGuardText = spokenSoFar.takeLast(48)
            echoGuardUntilMs = System.currentTimeMillis() + 8_000L
        }
        activeTurnGen++
        activeStreamJob?.cancel()
        activeStreamJob = null
        stopBargeInMonitor()
        stopSpeakingOnly(markInterrupted = true)
        isMuted = false
        errorMessage = null
        startListening()
    }

    fun stopAll(playExitChime: Boolean = false) {
        activeTurnGen++
        resumeListeningJob?.cancel()
        activeStreamJob?.cancel()
        revealJob?.cancel()
        stopBargeInMonitor()
        stopSpeakingPulse()
        stopListeningOnly()
        stopSpeakingOnly(markInterrupted = false)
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

    fun startListening() {
        if (disposed || isMuted) return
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
            startOnDeviceSenseVoiceListening()
            return
        }

        // Priority 2: System SpeechRecognizer (GMS / Pixel / Samsung devices with system ASR).
        usingOnDeviceSenseVoice = false
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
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
            if (disposed || isMuted) return@post
            runCatching {
                speechRecognizer?.destroy()
                val rec = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = rec
                rec.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        recognizerListening = true
                        phase = LiveVoicePhase.LISTENING
                    }

                    override fun onBeginningOfSpeech() {
                        phase = LiveVoicePhase.LISTENING
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        updateAudioEnergy(0.16f + norm * 0.84f)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        recognizerListening = false
                    }

                    override fun onError(error: Int) {
                        recognizerListening = false
                        if (disposed || isMuted) return
                        when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                            -> {
                                val partial = liveTranscript.trim()
                                liveTranscript = ""
                                if (partial.isNotEmpty()) {
                                    submitUserUtterance(partial)
                                } else {
                                    scheduleResumeListening(250L)
                                }
                            }
                            SpeechRecognizer.ERROR_CLIENT -> Unit
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                                phase = LiveVoicePhase.IDLE
                                hintMessage = "请授予麦克风权限以开启语音收音，或点下方直接输入"
                            }
                            else -> {
                                phase = LiveVoicePhase.IDLE
                                hintMessage = "语音识别服务暂不可用（代码 $error），点击下方中央可直接打字对话"
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        recognizerListening = false
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        val fallback = liveTranscript.trim()
                        liveTranscript = ""
                        val finalSpoken = text.ifEmpty { fallback }
                        if (finalSpoken.isNotEmpty()) {
                            submitUserUtterance(finalSpoken)
                        } else if (!isMuted) {
                            scheduleResumeListening(220L)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        if (partial.isNotEmpty()) {
                            liveTranscript = partial
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 750L)
                }
                rec.startListening(intent)
                phase = LiveVoicePhase.LISTENING
            }.onFailure {
                phase = LiveVoicePhase.IDLE
                hintMessage = "语音识别初始化失败，点下方中央可直接打字实时语音对话"
            }
        }
    }

    private fun startOnDeviceSenseVoiceListening() {
        stopListeningOnly()
        OnDeviceSenseVoiceRecognizer.warmUpIfInstalled(appContext)
        val gen = activeTurnGen
        senseVoiceListenJob = scope.launch {
            PcmMicrophoneHelper.runContinuousVadLoop(
                preferCommunication = true,
                onReady = {
                    if (!disposed && !isMuted && gen == activeTurnGen) {
                        phase = LiveVoicePhase.LISTENING
                    }
                },
                onEnergy = { energy ->
                    if (!disposed && !isMuted && gen == activeTurnGen && phase == LiveVoicePhase.LISTENING) {
                        updateAudioEnergy(0.14f + energy * 0.86f)
                    }
                },
                onSpeechStateChange = { speaking ->
                    if (!disposed && !isMuted && gen == activeTurnGen && phase == LiveVoicePhase.LISTENING) {
                        liveTranscript = if (speaking) "正在聆听你的声音…" else ""
                    }
                },
                onUtterance = { samples ->
                    if (disposed || isMuted || gen != activeTurnGen) return@runContinuousVadLoop
                    liveTranscript = "离线识别中…"
                    val transcript = OnDeviceSenseVoiceRecognizer.transcribe(appContext, samples)
                    if (disposed || isMuted || gen != activeTurnGen) return@runContinuousVadLoop
                    val spoken = transcript?.text?.trim().orEmpty()
                    liveTranscript = ""
                    if (spoken.isNotEmpty()) {
                        submitUserUtterance(spoken)
                    } else {
                        scheduleResumeListening(200L)
                    }
                },
                onError = { err ->
                    if (!disposed && !isMuted && gen == activeTurnGen) {
                        phase = LiveVoicePhase.IDLE
                        hintMessage = err
                    }
                },
            )
        }
    }

    private fun stopListeningOnly() {
        recognizerListening = false
        senseVoiceListenJob?.cancel()
        senseVoiceListenJob = null
        liveTranscript = ""
        mainHandler.post {
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
    }

    private fun scheduleResumeListening(delayMs: Long) {
        resumeListeningJob?.cancel()
        resumeListeningJob = scope.launch {
            delay(delayMs)
            if (!disposed && !isMuted && activeStreamJob?.isActive != true && activeSpeakingTurnId == null) {
                startListening()
            }
        }
    }

    /** Submits either recognized voice transcript OR inline text prompt into the real-time pipeline. */
    fun submitUserUtterance(rawText: String) {
        var text = rawText.trim()
        if (text.isEmpty() || disposed) return

        // Strip leading AI echo captured right after barge-in (e.g. "我刚刚。" -> dropped; "我刚刚等一下..." -> "等一下...")
        if (System.currentTimeMillis() < echoGuardUntilMs && echoGuardText.isNotEmpty()) {
            val cleaned = LiveVoiceBargeInFilter.stripLeadingEcho(text, echoGuardText)
            echoGuardUntilMs = 0L
            if (cleaned.isEmpty()) {
                if (!isMuted) scheduleResumeListening(140L)
                return
            }
            text = cleaned
        }

        val gen = ++activeTurnGen
        resumeListeningJob?.cancel()
        activeStreamJob?.cancel()
        stopListeningOnly()
        stopSpeakingOnly(markInterrupted = false)
        errorMessage = null

        val userSpokenLang = LiveDetectedLanguage.detectFromTranscript(text, lastDetectedLanguage.bcp47)
        lastDetectedLanguage = userSpokenLang
        val resolution = LiveReplyLanguageDirective.resolve(
            utterance = text,
            spokenLanguage = userSpokenLang,
            currentSessionOverride = sessionReplyLanguageOverride,
        )
        sessionReplyLanguageOverride = resolution.nextSessionOverride
        val replyLang = resolution.effectiveReplyLanguage

        turns = (turns + LiveVoiceTurn(isUser = true, fullText = text)).takeLast(24)
        phase = LiveVoicePhase.THINKING
        if (settingsStore.current.playLiveChimes) {
            playChime(LiveChimeKind.THINKING)
        }

        // 1. Native Live Weather Card fast-path (prioritizes real GPS over VPN IP & honors user reply language!)
        val capabilities = io.github.hakunm.deepseekharness.local.NativeCapabilitySettingsStore(appContext).load()
        val privacy = capabilities.effectiveLocationPrivacy
        fun canUseLocation(tool: String, explicit: Boolean) = capabilities.locationAndWeather &&
            (explicit || (capabilities.allowsDeviceLocation && local.permission.allowsWithoutConfirmation(
                tool, privacy == LocationPrivacyLevel.PRECISE)))
        val weatherQuery = LiveWeatherQueryDetector.detect(text)
        val placeQuery = if (weatherQuery == null) LivePlaceQueryDetector.detect(text) else null
        val needsDeviceLocation = when {
            weatherQuery != null -> weatherQuery.cityQuery.isNullOrBlank()
            placeQuery != null -> AndroidLivePlaceService.explicitArea(placeQuery.locationQuery) == null
            else -> false
        }
        val language = replyLang ?: userSpokenLang
        locationPrompt(appContext, privacy, needsDeviceLocation, language)?.let { prompt ->
            if (privacy == LocationPrivacyLevel.CITY) requestCoarseLocation()
            val turn = LiveVoiceTurn(isUser = false, fullText = prompt)
            turns = (turns + turn).takeLast(24)
            speakDirectOnce(turn.id, prompt, language)
            return
        }
        if (weatherQuery != null && canUseLocation("get_weather", !needsDeviceLocation)) {
            activeStreamJob = scope.launch {
                val snapshot = LiveWeatherService.fetchForDevice(
                    appContext, weatherQuery.cityQuery, weatherQuery.asksTomorrow, language, privacy,
                )
                if (gen != activeTurnGen || disposed) return@launch
                if (snapshot != null) {
                    if (settingsStore.current.playLiveChimes) {
                        playChime(LiveChimeKind.CARD_READY)
                    }
                    val sync = settingsStore.current.syncTextWithSpeech
                    val turn = LiveVoiceTurn(
                        isUser = false,
                        fullText = snapshot.spokenSummary,
                        revealedLength = if (sync && ttsReady) 0 else snapshot.spokenSummary.length,
                        weatherCard = snapshot,
                        sources = listOf(LiveSourceChip(snapshot.sourceDomain, snapshot.sourceUrl)),
                    )
                    turns = (turns + turn).takeLast(24)
                    speakDirectOnce(turn.id, snapshot.spokenSummary, language)
                    return@launch
                }
                // If weather lookup couldn't resolve, fall through seamlessly to Flash LLM
                runFlashLlmTurn(gen, replyLang, resolution.isUserLocked, userSpokenLang)
            }
            return
        }

        // 2. ChatGPT-Parity Interactive Place Cards fast-path (nearby brands, food, attractions + #1 closest venue intro)
        if (placeQuery != null && canUseLocation("search_places", !needsDeviceLocation)) {
            activeStreamJob = scope.launch {
                refreshActiveRoute()
                val placeResult = AndroidLivePlaceService.searchAndEnrichPlaces(
                    context = appContext,
                    userPrompt = text,
                    query = placeQuery.searchKeyword,
                    locationQuery = placeQuery.locationQuery,
                    categoryLabel = placeQuery.categoryLabel,
                    replyLanguage = language,
                    flashRoute = activeRoute,
                    approvedPrivacy = privacy,
                    chatClient = chatClient,
                )
                if (gen != activeTurnGen || disposed) return@launch
                if (placeResult != null && placeResult.places.isNotEmpty()) {
                    if (settingsStore.current.playLiveChimes) {
                        playChime(LiveChimeKind.CARD_READY)
                    }
                    val sync = settingsStore.current.syncTextWithSpeech
                    val turn = LiveVoiceTurn(
                        isUser = false,
                        fullText = placeResult.introText,
                        revealedLength = if (sync && ttsReady) 0 else placeResult.introText.length,
                        places = placeResult.places,
                    )
                    turns = (turns + turn).takeLast(24)
                    speakDirectOnce(turn.id, placeResult.spokenSummary, language)
                    return@launch
                }
                // Seamless fallback to Flash LLM when offline or no POI match
                runFlashLlmTurn(gen, replyLang, resolution.isUserLocked, userSpokenLang)
            }
            return
        }

        // 3. Low-latency Fastest Flash Model streaming turn
        activeStreamJob = scope.launch {
            runFlashLlmTurn(gen, replyLang, resolution.isUserLocked, userSpokenLang)
        }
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
        val useStreamPipeline = effectiveOnDeviceTts != null || shouldUseCloudExpressive(settings)
        val syncReveal = settings.syncTextWithSpeech && (ttsReady || useStreamPipeline)
        turns = (turns + LiveVoiceTurn(
            id = assistantTurnId,
            isUser = false,
            fullText = "",
            revealedLength = 0,
        )).takeLast(24)

        activeSpeakingTurnId = assistantTurnId
        streamFinishedForSpeaking = false
        if (useStreamPipeline) startCloudPlaybackLoop(gen, assistantTurnId)

        var spokenCursor = 0
        var enqueuedAny = false
        val startedAt = SystemClock.elapsedRealtime()
        var recordedTtft = false

        try {
            val result = withContext(Dispatchers.IO) {
                chatClient.completeWithTools(
                    provider = route.provider,
                    model = route.modelId,
                    messages = requestMessages,
                    effort = "none",
                    toolsJson = null,
                    onProgress = { partial ->
                        val rawStreamClean = stripMarkdownPreservingCues(partial.content)
                        val displayClean = LiveEmotionCue.stripCues(rawStreamClean)
                        if (displayClean.isNotEmpty() && !recordedTtft) {
                            recordedTtft = true
                            val ttft = (SystemClock.elapsedRealtime() - startedAt).toInt()
                            mainHandler.post { settingsStore.recordTTFT(route.provider.id, route.modelId, ttft) }
                        }
                        if (displayClean.isNotEmpty()) {
                            mainHandler.post {
                                if (gen != activeTurnGen || disposed) return@post
                                updateAssistantTurn(assistantTurnId) { existing ->
                                    existing.copy(
                                        fullText = displayClean,
                                        revealedLength = if (syncReveal) existing.revealedLength else displayClean.length,
                                    )
                                }
                                val (chunks, nextCursor) = extractReadySpeechChunks(rawStreamClean, spokenCursor, flushAll = false)
                                if (chunks.isNotEmpty()) {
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
                    },
                ).getOrThrow()
            }

            if (gen != activeTurnGen || disposed) return
            val finalRaw = stripMarkdownPreservingCues(result.content).ifBlank { result.content.trim() }
            val finalClean = LiveEmotionCue.stripCues(finalRaw)
            val sources = LiveSourceExtractor.extractSources(result.content)
            updateAssistantTurn(assistantTurnId) { existing ->
                existing.copy(
                    fullText = finalClean,
                    revealedLength = if (syncReveal) existing.revealedLength else finalClean.length,
                    sources = sources,
                )
            }
            val (tailChunks, finalCursor) = extractReadySpeechChunks(finalRaw, spokenCursor, flushAll = true)
            spokenCursor = finalCursor
            tailChunks.forEach { chunk ->
                val cleanChunk = LiveEmotionCue.stripCues(chunk)
                if (cleanChunk.isNotBlank()) {
                    val firstEver = !enqueuedAny
                    enqueuedAny = true
                    val chunkLang = LiveDetectedLanguage.detectFromTranscript(cleanChunk, ttsFallbackLang.bcp47)
                    if (useStreamPipeline) {
                        enqueueStreamChunk(gen, assistantTurnId, chunk, cleanChunk, finalClean.length, chunkLang, settings, effectiveOnDeviceTts)
                    } else {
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
                    if (!isMuted) scheduleResumeListening(420L) else phase = LiveVoicePhase.MUTED
                }
            } else if (!enqueuedAny || !ttsReady || pendingUtteranceIds.isEmpty()) {
                snapRevealTo(assistantTurnId, finalClean.length)
                stopBargeInMonitor()
                stopSpeakingPulse()
                activeSpeakingTurnId = null
                if (!isMuted) scheduleResumeListening(420L) else phase = LiveVoicePhase.MUTED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (gen != activeTurnGen || disposed) return
            streamFinishedForSpeaking = true
            cloudQueueChannel?.close()
            activeSpeakingTurnId = null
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
            var trackSampleRate = 0
            try {
                for (task in ch) {
                    if (stopCloudFlag.get() || gen != activeTurnGen || disposed) break
                    val synthResult = task.audioDeferred.await()
                    if (stopCloudFlag.get() || gen != activeTurnGen || disposed) break

                    val payload = synthResult.getOrNull()
                    if (payload is StreamedAudioPayload.RawPcm && payload.samples.isNotEmpty()) {
                        if (track == null || trackSampleRate != payload.sampleRate) {
                            track?.let { runCatching { it.stop(); it.release() } }
                            track = createStreamingTrack(payload.sampleRate)
                            trackSampleRate = payload.sampleRate
                            synchronized(playbackLock) { activeAudioTrack = track }
                            track?.play()
                        }
                        withContext(Dispatchers.Main.immediate) {
                            if (gen == activeTurnGen && !disposed) {
                                phase = LiveVoicePhase.SPEAKING
                                startBargeInMonitorIfEligible(gen)
                            }
                        }
                        writePcmGaplessly(track, payload.samples, payload.sampleRate, gen, task.turnId, task.endOffset)
                        continue
                    }

                    val audio = (payload as? StreamedAudioPayload.CloudAudio)?.audio
                    if (audio != null && audio.isWav24k) {
                        val rawPcm = PcmAudioTools.parsePcm16MonoWav(audio.bytes, 24_000)
                        if (rawPcm != null && rawPcm.isNotEmpty()) {
                            val pcm = PcmAudioTools.trimSilenceAndFade(rawPcm, 24_000)
                            if (track == null || trackSampleRate != 24_000) {
                                track?.let { runCatching { it.stop(); it.release() } }
                                track = createStreamingTrack(24_000)
                                trackSampleRate = 24_000
                                synchronized(playbackLock) { activeAudioTrack = track }
                                track?.play()
                            }
                            withContext(Dispatchers.Main.immediate) {
                                if (gen == activeTurnGen && !disposed) {
                                    phase = LiveVoicePhase.SPEAKING
                                    startBargeInMonitorIfEligible(gen)
                                }
                            }
                            writePcmGaplessly(track, pcm, 24_000, gen, task.turnId, task.endOffset)
                            continue
                        }
                    }

                    if (audio != null) {
                        // MP3 / non-24k WAV fallback via MediaPlayer
                        track?.let { runCatching { it.stop(); it.release() } }
                        synchronized(playbackLock) { if (activeAudioTrack === track) activeAudioTrack = null }
                        track = null; trackSampleRate = 0
                        playEncodedBytesSync(audio.bytes, gen, task.turnId, task.endOffset)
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
                        withContext(Dispatchers.Main.immediate) {
                            if (gen == activeTurnGen && !disposed) {
                                if (ttsReady) {
                                    enqueueTtsChunk(task.turnId, task.displayText, task.endOffset, task.lang, flush = false)
                                } else {
                                    snapRevealTo(task.turnId, task.endOffset)
                                }
                            }
                        }
                    }
                }
            } finally {
                track?.let { t ->
                    runCatching {
                        if (!stopCloudFlag.get()) {
                            // Drain final buffered frames naturally before releasing
                            delay(140L)
                        }
                        t.stop()
                        t.release()
                    }
                }
                synchronized(playbackLock) {
                    if (activeAudioTrack === track) activeAudioTrack = null
                }
                withContext(Dispatchers.Main.immediate) {
                    if (gen == activeTurnGen && !disposed && activeSpeakingTurnId == turnId && pendingUtteranceIds.isEmpty()) {
                        stopBargeInMonitor()
                        updateAudioEnergy(0.16f, force = true)
                        activeSpeakingTurnId = null
                        if (!isMuted && activeStreamJob?.isActive != true) {
                            scheduleResumeListening(420L)
                        } else if (isMuted) {
                            phase = LiveVoicePhase.MUTED
                        }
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
        val deferred = if (onDeviceEngine != null) {
            scope.async(Dispatchers.IO) {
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
            scope.async(Dispatchers.IO) {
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

    private fun createStreamingTrack(sampleRate: Int = 24_000): AudioTrack? = runCatching {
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
            .build()
    }.getOrNull()

    private suspend fun writePcmGaplessly(
        track: AudioTrack?,
        pcm: ShortArray,
        sampleRate: Int,
        gen: Long,
        turnId: String,
        endOffset: Int,
    ) {
        track ?: return
        val startOffset = withContext(Dispatchers.Main.immediate) {
            turns.firstOrNull { it.id == turnId }?.revealedLength ?: 0
        }
        val chunkFrames = (sampleRate / 20).coerceAtLeast(800) // 50ms chunks for smooth real-time energy & word reveal
        var pos = 0
        while (pos < pcm.size && !stopCloudFlag.get() && gen == activeTurnGen && !disposed) {
            val count = (pcm.size - pos).coerceAtMost(chunkFrames)
            val written = runCatching { track.write(pcm, pos, count, AudioTrack.WRITE_BLOCKING) }.getOrDefault(-1)
            if (written <= 0) break
            pos += written
            val energy = PcmAudioTools.computeRmsEnergy(pcm, (pos - written).coerceAtLeast(0), written)
            val pct = (pos.toDouble() / pcm.size.coerceAtLeast(1)).coerceIn(0.0, 1.0)
            val targetRev = startOffset + ((endOffset - startOffset) * (pct * 1.05).coerceAtMost(1.0)).toInt()
            withContext(Dispatchers.Main.immediate) {
                if (gen == activeTurnGen && !disposed) {
                    updateAudioEnergy(energy)
                    if (settingsStore.current.syncTextWithSpeech) snapRevealTo(turnId, targetRev)
                }
            }
        }
        withContext(Dispatchers.Main.immediate) {
            if (gen == activeTurnGen && !disposed) snapRevealTo(turnId, endOffset)
        }
    }

    private suspend fun playEncodedBytesSync(
        bytes: ByteArray,
        gen: Long,
        turnId: String,
        endOffset: Int,
    ) {
        val tmp = File(appContext.cacheDir, "live-tts-${UUID.randomUUID()}.mp3")
        var mp: MediaPlayer? = null
        try {
            tmp.writeBytes(bytes)
            val player = MediaPlayer()
            mp = player
            synchronized(playbackLock) { activeMediaPlayer = player }
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            player.setDataSource(tmp.absolutePath)
            player.prepare()
            withContext(Dispatchers.Main.immediate) {
                if (gen == activeTurnGen && !disposed) {
                    phase = LiveVoicePhase.SPEAKING
                    startSpeakingPulse()
                    startBargeInMonitorIfEligible(gen)
                    animateRevealTo(turnId, endOffset)
                }
            }
            player.start()
            while (player.isPlaying && !stopCloudFlag.get() && gen == activeTurnGen && !disposed) {
                delay(45L)
            }
            withContext(Dispatchers.Main.immediate) {
                stopSpeakingPulse()
                if (gen == activeTurnGen && !disposed) snapRevealTo(turnId, endOffset)
            }
        } catch (_: Exception) {
        } finally {
            mp?.let { player ->
                synchronized(playbackLock) {
                    if (activeMediaPlayer === player) activeMediaPlayer = null
                }
                runCatching { if (player.isPlaying) player.stop() }
                runCatching { player.release() }
            }
            runCatching { tmp.delete() }
        }
    }

    private fun speakDirectOnce(turnId: String, text: String, lang: LiveDetectedLanguage) {
        val clean = LiveEmotionCue.stripCues(text)
        val settings = settingsStore.current
        if (clean.isBlank()) {
            if (!isMuted) scheduleResumeListening(260L) else phase = LiveVoicePhase.MUTED
            return
        }
        val gen = activeTurnGen
        val onDeviceTts = resolveEffectiveOnDeviceTts(settings)
        if (onDeviceTts != null || shouldUseCloudExpressive(settings)) {
            activeSpeakingTurnId = turnId
            streamFinishedForSpeaking = true
            startCloudPlaybackLoop(gen, turnId)
            val (chunks, _) = extractReadySpeechChunks(text, 0, flushAll = true)
            var offset = 0
            chunks.forEach { chunk ->
                val cleanChunk = LiveEmotionCue.stripCues(chunk)
                offset = (offset + cleanChunk.length).coerceAtMost(clean.length)
                if (cleanChunk.isNotBlank()) {
                    enqueueStreamChunk(gen, turnId, chunk, cleanChunk, offset, lang, settings, onDeviceTts)
                }
            }
            cloudQueueChannel?.close()
            return
        }
        if (!ttsReady) {
            snapRevealTo(turnId, clean.length)
            if (!isMuted) scheduleResumeListening(260L) else phase = LiveVoicePhase.MUTED
            return
        }
        activeSpeakingTurnId = turnId
        streamFinishedForSpeaking = true
        enqueueTtsChunk(turnId, clean, clean.length, lang, flush = true)
    }

    private fun enqueueTtsChunk(
        turnId: String,
        chunk: String,
        endCharOffset: Int,
        lang: LiveDetectedLanguage,
        flush: Boolean,
    ) {
        val engine = tts ?: return
        val cleanChunk = LiveEmotionCue.stripCues(chunk)
        if (!ttsReady || cleanChunk.isBlank()) return
        val settings = settingsStore.current
        val voice = settings.activeVoice
        val utteranceId = "live-${UUID.randomUUID().toString().take(8)}"
        chunkEndOffsetByUtterance[utteranceId] = turnId to endCharOffset
        pendingUtteranceIds.add(utteranceId)
        val effectiveLang = if (cleanChunk.trim().length >= 3) {
            LiveDetectedLanguage.detectFromTranscript(cleanChunk, lang.bcp47)
        } else lang
        runCatching {
            engine.language = effectiveLang.ttsLocale
            engine.setPitch(voice.pitch.coerceIn(0.65f, 1.4f))
            engine.setSpeechRate((settings.speechRate * voice.rateMultiplier).coerceIn(0.6f, 1.85f))
            engine.speak(cleanChunk, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, utteranceId)
        }
    }

    private fun stopSpeakingOnly(markInterrupted: Boolean) {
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
            t to p
        }
        if (trackToRelease != null || playerToRelease != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { trackToRelease?.pause(); trackToRelease?.flush(); trackToRelease?.stop(); trackToRelease?.release() }
                runCatching { playerToRelease?.stop(); playerToRelease?.release() }
            }
        }
        revealJob?.cancel()
        stopSpeakingPulse()
        pendingUtteranceIds.clear()
        chunkEndOffsetByUtterance.clear()
        streamFinishedForSpeaking = true
        activeSpeakingTurnId = null
        runCatching { tts?.stop() }
        if (markInterrupted && currentTurnId != null) {
            updateAssistantTurn(currentTurnId) { existing ->
                existing.copy(interrupted = true)
            }
        }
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
