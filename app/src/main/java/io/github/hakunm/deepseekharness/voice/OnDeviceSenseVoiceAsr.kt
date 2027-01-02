package io.github.hakunm.deepseekharness.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure on-device offline 5-language (ZH / EN / JA / KO / Cantonese) ASR pack powered by
 * FunAudioLLM SenseVoiceSmall INT8 + k2-fsa/sherpa-onnx v1.13.8 (Apache-2.0 / MIT).
 *
 * Works on 100% of Android devices (vivo / Huawei / Xiaomi / OPPO / Honor / Pixel / Samsung)
 * with ZERO Google Play Services dependency and ZERO third-party API Key requirement.
 * Mirrors iOS `OnDeviceSenseVoiceRecognizer` + `OnDeviceVoiceModelPack.senseVoiceMultilingualASR`.
 */
object SenseVoicePackSpec {
    const val PACK_ID = "sensevoice-multilingual-int8"
    const val DISPLAY_NAME = "SenseVoice 五语种离线语音识别"
    const val SUBTITLE = "228 MB · 中/英/日/韩/粤自动秒辨 · 无需 Google 服务 · 免 API Key · MIT"
    const val REPO_ID = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"
    const val SAMPLE_RATE = 16_000

    data class PackFile(
        val fileName: String,
        val expectedBytes: Long,
        val minValidBytes: Long,
    )

    val files: List<PackFile> = listOf(
        PackFile("tokens.txt", expectedBytes = 315_894L, minValidBytes = 10_000L),
        PackFile("model.int8.onnx", expectedBytes = 239_233_841L, minValidBytes = 150_000_000L),
    )

    val totalBytes: Long = files.sumOf { it.expectedBytes }

    data class MirrorEndpoint(val label: String, val baseUrl: String)

    /** China-friendly HF-Mirror first, automatic fallback to official Hugging Face. */
    val mirrors: List<MirrorEndpoint> = listOf(
        MirrorEndpoint("HF-Mirror 镜像", "https://hf-mirror.com/$REPO_ID/resolve/main"),
        MirrorEndpoint("Hugging Face 官方", "https://huggingface.co/$REPO_ID/resolve/main"),
    )
}

sealed interface SenseVoiceInstallState {
    data object NotInstalled : SenseVoiceInstallState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val mirrorLabel: String,
    ) : SenseVoiceInstallState {
        val percent: Int
            get() = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
    }
    data object Installed : SenseVoiceInstallState
    data class Failed(val message: String) : SenseVoiceInstallState
}

/**
 * Resumable multi-mirror downloader & lifecycle store for the on-device SenseVoice ASR pack.
 */
object SenseVoiceModelManager {
    private const val TAG = "SenseVoiceManager"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _state = MutableStateFlow<SenseVoiceInstallState>(SenseVoiceInstallState.NotInstalled)
    val state: StateFlow<SenseVoiceInstallState> = _state

    @Volatile
    private var downloadJob: Job? = null

    fun modelDir(context: Context): File =
        File(context.applicationContext.filesDir, "on_device_asr/${SenseVoicePackSpec.PACK_ID}")

    fun isInstalled(context: Context): Boolean {
        val dir = modelDir(context)
        return SenseVoicePackSpec.files.all { spec ->
            val f = File(dir, spec.fileName)
            f.isFile && f.length() >= spec.minValidBytes
        }
    }

    fun refreshState(context: Context): SenseVoiceInstallState {
        if (downloadJob?.isActive == true) return _state.value
        val next = if (isInstalled(context)) SenseVoiceInstallState.Installed else SenseVoiceInstallState.NotInstalled
        _state.value = next
        return next
    }

    fun startDownload(context: Context) {
        val appCtx = context.applicationContext
        if (isInstalled(appCtx)) {
            _state.value = SenseVoiceInstallState.Installed
            return
        }
        if (downloadJob?.isActive == true) return

        downloadJob = scope.launch {
            val dir = modelDir(appCtx).apply { mkdirs() }
            try {
                var completedBytes = 0L
                for (fileSpec in SenseVoicePackSpec.files) {
                    val target = File(dir, fileSpec.fileName)
                    if (target.isFile && target.length() >= fileSpec.minValidBytes) {
                        completedBytes += target.length()
                        continue
                    }
                    downloadSingleFileWithMirrors(
                        fileSpec = fileSpec,
                        target = target,
                        completedBefore = completedBytes,
                    )
                    completedBytes += target.length()
                }
                if (isInstalled(appCtx)) {
                    _state.value = SenseVoiceInstallState.Installed
                    OnDeviceSenseVoiceRecognizer.warmUpIfInstalled(appCtx)
                } else {
                    _state.value = SenseVoiceInstallState.Failed("离线语音包校验未通过，请重试下载")
                }
            } catch (ce: CancellationException) {
                _state.value = if (isInstalled(appCtx)) SenseVoiceInstallState.Installed else SenseVoiceInstallState.NotInstalled
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "SenseVoice download failed", e)
                _state.value = SenseVoiceInstallState.Failed(
                    e.message?.takeIf { it.isNotBlank() } ?: "离线语音包下载失败，请检查网络后重试",
                )
            }
        }
    }

    fun cancelDownload(context: Context) {
        downloadJob?.cancel()
        downloadJob = null
        refreshState(context)
    }

    fun deletePack(context: Context) {
        downloadJob?.cancel()
        downloadJob = null
        OnDeviceSenseVoiceRecognizer.release()
        runCatching { modelDir(context).deleteRecursively() }
        _state.value = SenseVoiceInstallState.NotInstalled
    }

    private suspend fun downloadSingleFileWithMirrors(
        fileSpec: SenseVoicePackSpec.PackFile,
        target: File,
        completedBefore: Long,
    ) {
        val part = File(target.parentFile, "${fileSpec.fileName}.part")
        var lastError: Throwable? = null

        for (mirror in SenseVoicePackSpec.mirrors) {
            currentCoroutineContext().ensureActive()
            val url = "${mirror.baseUrl}/${fileSpec.fileName}"
            try {
                var existing = if (part.isFile) part.length() else 0L
                if (existing > fileSpec.expectedBytes + 1_048_576L) {
                    part.delete()
                    existing = 0L
                }
                _state.value = SenseVoiceInstallState.Downloading(
                    downloadedBytes = completedBefore + existing,
                    totalBytes = SenseVoicePackSpec.totalBytes,
                    mirrorLabel = mirror.label,
                )

                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "DSHarnessGo-Android/1.1.0")
                if (existing > 0L) {
                    reqBuilder.header("Range", "bytes=$existing-")
                }

                http.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        if (resp.code == 416) {
                            part.delete()
                        }
                        throw IllegalStateException("HTTP ${resp.code} (${mirror.label})")
                    }
                    val body = resp.body ?: throw IllegalStateException("响应体为空 (${mirror.label})")
                    val append = resp.code == 206 && existing > 0L
                    var written = if (append) existing else 0L
                    if (!append && part.exists()) part.delete()

                    RandomAccessFile(part, "rw").use { raf ->
                        if (append) raf.seek(written) else raf.setLength(0L)
                        val buf = ByteArray(64 * 1024)
                        val stream = body.byteStream()
                        var lastEmit = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = stream.read(buf)
                            if (n <= 0) break
                            raf.write(buf, 0, n)
                            written += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 160L) {
                                lastEmit = now
                                _state.value = SenseVoiceInstallState.Downloading(
                                    downloadedBytes = completedBefore + written,
                                    totalBytes = SenseVoicePackSpec.totalBytes,
                                    mirrorLabel = mirror.label,
                                )
                            }
                        }
                    }

                    if (written < fileSpec.minValidBytes) {
                        throw IllegalStateException("文件不完整（$written bytes）")
                    }
                    if (target.exists()) target.delete()
                    if (!part.renameTo(target)) {
                        part.copyTo(target, overwrite = true)
                        part.delete()
                    }
                    _state.value = SenseVoiceInstallState.Downloading(
                        downloadedBytes = completedBefore + target.length(),
                        totalBytes = SenseVoicePackSpec.totalBytes,
                        mirrorLabel = mirror.label,
                    )
                    return
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "Mirror ${mirror.label} failed for ${fileSpec.fileName}: ${e.message}")
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("所有镜像源均不可达")
    }
}

data class SenseVoiceTranscript(
    val text: String,
    val rawLangTag: String,
    val rawEvent: String,
    val elapsedMs: Long,
)

/**
 * Thread-safe singleton wrapper around `com.k2fsa.sherpa.onnx.OfflineRecognizer` for SenseVoiceSmall INT8.
 * Mirrors iOS `OnDeviceSenseVoiceRecognizer` (soft-AGC normalization, `<|...|>` tag cleanup, BGM filter, idle unload).
 */
object OnDeviceSenseVoiceRecognizer {
    private const val TAG = "SenseVoiceASR"
    private val asrExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "dsh-sensevoice-asr").apply { isDaemon = true }
    }
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleUnloadJob: Job? = null

    @Volatile
    private var recognizer: OfflineRecognizer? = null
    @Volatile
    private var loadedDirPath: String? = null

    fun warmUpIfInstalled(context: Context) {
        val appCtx = context.applicationContext
        if (!SenseVoiceModelManager.isInstalled(appCtx)) return
        val dir = SenseVoiceModelManager.modelDir(appCtx)
        asrExecutor.execute {
            idleUnloadJob?.cancel()
            ensureLoadedOnWorker(dir)
        }
    }

    fun scheduleIdleUnload(afterMs: Long = 90_000L) {
        idleUnloadJob?.cancel()
        idleUnloadJob = idleScope.launch {
            delay(afterMs.coerceAtLeast(10_000L))
            release()
        }
    }

    fun release() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        asrExecutor.execute {
            runCatching { recognizer?.release() }
            recognizer = null
            loadedDirPath = null
        }
    }

    suspend fun transcribe(context: Context, samples16k: FloatArray): SenseVoiceTranscript? {
        if (samples16k.size < 1_600) return null // < 100ms
        val appCtx = context.applicationContext
        if (!SenseVoiceModelManager.isInstalled(appCtx)) return null
        val dir = SenseVoiceModelManager.modelDir(appCtx)

        return withContext(Dispatchers.IO) {
            val future = asrExecutor.submit<SenseVoiceTranscript?> {
                idleUnloadJob?.cancel()
                val rec = ensureLoadedOnWorker(dir) ?: return@submit null
                val normalized = normalizeForAsr(samples16k)
                if (normalized.isEmpty()) return@submit null

                val startNs = System.nanoTime()
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(normalized, SenseVoicePackSpec.SAMPLE_RATE)
                    rec.decode(stream)
                    val res = rec.getResult(stream)
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    parseResult(
                        rawText = res.text,
                        rawLang = res.lang,
                        rawEvent = res.event,
                        elapsedMs = elapsedMs,
                    )
                } finally {
                    runCatching { stream.release() }
                }
            }
            try {
                future.get()
            } catch (e: Exception) {
                Log.w(TAG, "SenseVoice transcribe error", e)
                null
            }
        }
    }

    private fun ensureLoadedOnWorker(dir: File): OfflineRecognizer? {
        if (recognizer != null && loadedDirPath == dir.absolutePath) {
            return recognizer
        }
        val modelFile = File(dir, "model.int8.onnx")
        val tokensFile = File(dir, "tokens.txt")
        if (!modelFile.isFile || !tokensFile.isFile) return null

        runCatching { recognizer?.release() }
        recognizer = null
        loadedDirPath = null

        return runCatching {
            val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val cfg = OfflineRecognizerConfig(
                featConfig = FeatureConfig(
                    sampleRate = SenseVoicePackSpec.SAMPLE_RATE,
                    featureDim = 80,
                ),
                modelConfig = OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = modelFile.absolutePath,
                        language = "auto",
                        useInverseTextNormalization = true,
                    ),
                    tokens = tokensFile.absolutePath,
                    numThreads = cpuThreads,
                    debug = false,
                    provider = "cpu",
                ),
            )
            OfflineRecognizer(assetManager = null, config = cfg).also {
                recognizer = it
                loadedDirPath = dir.absolutePath
                Log.i(TAG, "Loaded SenseVoice INT8 (${cpuThreads} threads) from ${dir.name}")
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to initialize sherpa-onnx SenseVoice recognizer", err)
        }.getOrNull()
    }

    /**
     * Soft-AGC + DC-offset removal matching iOS `OnDeviceSenseVoiceRecognizer.normalizeForASR`:
     * boosts quiet arm's-length speech to target RMS ~0.11 (capped at 8x gain) with soft `tanh` clipping.
     */
    internal fun normalizeForAsr(samples: FloatArray): FloatArray {
        if (samples.isEmpty()) return FloatArray(0)
        var sum = 0.0
        for (s in samples) sum += s
        val mean = (sum / samples.size).toFloat()

        var sumSq = 0.0
        var peak = 0f
        for (s in samples) {
            val v = s - mean
            sumSq += v * v
            val a = abs(v)
            if (a > peak) peak = a
        }
        val rms = sqrt(sumSq / samples.size).toFloat()
        if (rms < 0.0008f || peak < 0.003f) return FloatArray(0)

        val targetRms = 0.11f
        val gain = (targetRms / rms).coerceIn(1.0f, 8.0f)
        val out = FloatArray(samples.size)
        for (i in samples.indices) {
            val scaled = (samples[i] - mean) * gain
            out[i] = if (abs(scaled) > 0.90f) tanh(scaled.toDouble()).toFloat() else scaled
        }
        return out
    }

    private val METADATA_TAG_REGEX = Regex("""<\|[^|>]+\|>""")

    internal fun stripMetadataTags(raw: String): String =
        METADATA_TAG_REGEX.replace(raw, "").replace(Regex("""\s+"""), " ").trim()

    internal fun parseResult(
        rawText: String,
        rawLang: String,
        rawEvent: String,
        elapsedMs: Long,
    ): SenseVoiceTranscript? {
        val cleaned = stripMetadataTags(rawText)
        if (cleaned.isEmpty() || cleaned.none { it.isLetterOrDigit() }) return null
        val upperEvent = rawEvent.uppercase()
        if ((upperEvent.contains("BGM") || upperEvent.contains("NOSPEECH") || upperEvent.contains("APPLAUSE")) &&
            cleaned.length <= 2
        ) {
            return null
        }
        return SenseVoiceTranscript(
            text = cleaned,
            rawLangTag = rawLang.trim(),
            rawEvent = rawEvent.trim(),
            elapsedMs = elapsedMs,
        )
    }
}

/**
 * Pure deterministic adaptive energy VAD state machine for 16 kHz mono PCM frames (40ms = 640 samples).
 * Maintains a 320ms pre-roll ring buffer so the opening consonant of every utterance is preserved,
 * tracks background noise floor dynamically, and emits clean utterance buffers after ~840ms silence.
 */
internal class AdaptivePcmUtteranceVad(
    private val sampleRate: Int = SenseVoicePackSpec.SAMPLE_RATE,
    private val frameSamples: Int = 640, // 40ms
    private val preRollFrames: Int = 8, // 320ms pre-roll
    private val onsetFrames: Int = 3, // 120ms speech confirmation
    private val pace: VoiceTurnPace = VoiceTurnPace.STANDARD,
    private val maxUtteranceSeconds: Int = LiveVoiceEndpointPolicy.MAX_UTTERANCE_SECONDS,
) {
    private val preRoll = ArrayDeque<FloatArray>(preRollFrames + 1)
    private val speechFrames = ArrayList<FloatArray>()
    private var noiseFloor = 0.010f
    private var consecutiveSpeech = 0
    private var consecutiveSilence = 0
    private var voicedFramesInUtterance = 0
    private var inSpeech = false
    private val maxFrames = (maxUtteranceSeconds * sampleRate) / frameSamples

    data class Utterance(val samples: FloatArray, val reason: VoiceReason, val durationMs: Long)
    val isSpeaking: Boolean get() = inSpeech
    val isCandidateOrSpeaking: Boolean get() = inSpeech || consecutiveSpeech > 0
    val silenceFrames get() = consecutiveSilence
    private val hasEnoughSpeech get() = voicedFramesInUtterance >= 6
    val shouldPreview get() = inSpeech && consecutiveSilence >= 5 && hasEnoughSpeech // 静音 200 ms
    val frameMs = frameSamples * 1000L / sampleRate
    private var leadingFrames = 0

    fun snapshot(count: Int = speechFrames.size): FloatArray {
        val out = FloatArray(count * frameSamples)
        for (i in 0 until count) speechFrames[i].copyInto(out, i * frameSamples)
        return out
    }

    fun reset() {
        preRoll.clear()
        speechFrames.clear()
        consecutiveSpeech = 0
        consecutiveSilence = 0
        voicedFramesInUtterance = 0
        inSpeech = false
    }

    /**
     * Feeds one normalized `FloatArray` frame (`-1f..1f`).
     * Returns `(normalizedEnergy 0..1, completedUtteranceOrNull)`.
     */
    fun processFrame(
        frame: FloatArray, activeText: String = "", previewPending: Boolean = false,
    ): Pair<Float, Utterance?> {
        var sumSq = 0.0
        for (s in frame) sumSq += s * s
        val rms = sqrt(sumSq / frame.size.coerceAtLeast(1)).toFloat()
        val energy = ((rms - 0.004f) / 0.14f).coerceIn(0f, 1f)

        val speechThreshold = max(noiseFloor * 2.5f, 0.018f).coerceAtMost(0.085f)
        val isVoice = rms >= if (inSpeech) speechThreshold * 0.65f else speechThreshold

        if (!inSpeech) {
            if (!isVoice) {
                noiseFloor = (noiseFloor * 0.94f + rms * 0.06f).coerceIn(0.004f, 0.032f)
                consecutiveSpeech = 0
                if (preRoll.size >= preRollFrames) preRoll.removeFirst()
                preRoll.addLast(frame.copyOf())
            } else {
                if (preRoll.size >= preRollFrames) preRoll.removeFirst()
                preRoll.addLast(frame.copyOf())
                consecutiveSpeech++
                if (consecutiveSpeech >= onsetFrames) {
                    inSpeech = true
                    consecutiveSilence = 0
                    voicedFramesInUtterance = consecutiveSpeech
                    speechFrames.clear()
                    speechFrames.addAll(preRoll)
                    leadingFrames = speechFrames.size - onsetFrames
                    preRoll.clear()
                }
            }
            return energy to null
        }

        // Currently inside an active spoken utterance
        speechFrames.add(frame.copyOf())
        if (isVoice) {
            consecutiveSilence = 0
            voicedFramesInUtterance++
        } else {
            consecutiveSilence++
        }

        val durationMs = (speechFrames.size - leadingFrames - consecutiveSilence) * frameMs
        val silenceMs = if (previewPending) maxOf(pace.silenceMs, 1200L)
            else LiveVoiceEndpointPolicy.effectiveSilenceMs(pace.silenceMs, activeText, durationMs)
        val silenceEndFrames = (silenceMs + frameMs - 1) / frameMs
        val reachedSilence = consecutiveSilence >= silenceEndFrames
        val reachedCap = speechFrames.size - leadingFrames >= maxFrames
        if (reachedSilence || reachedCap) {
            // Trim excess trailing silence (keep 200ms tail for natural decay)
            val trimTail = if (reachedSilence) (consecutiveSilence - 5).coerceAtLeast(0) else 0
            val keepCount = (speechFrames.size - trimTail).coerceAtLeast(1)
            val reason = if (reachedCap) VoiceReason.max_duration else VoiceReason.silence
            // 至少 240 ms 有声帧，过滤点击和敲击。
            val valid = if (hasEnoughSpeech) Utterance(snapshot(keepCount), reason, durationMs) else null
            reset()
            return energy to valid
        }

        return energy to null
    }
}

/**
 * Shared 16kHz mono `AudioRecord` helper with hardware AEC + NoiseSuppressor when available.
 */
internal object PcmMicrophoneHelper {
    @SuppressLint("MissingPermission")
    fun create16kRecorder(preferCommunication: Boolean): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SenseVoicePackSpec.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(3200)
        val sources = if (preferCommunication) {
            listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        } else {
            listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        }
        for (source in sources) {
            val rec = runCatching {
                AudioRecord(
                    source,
                    SenseVoicePackSpec.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 3,
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec?.release() }
        }
        return null
    }

    fun attachAudioEffects(audioSessionId: Int): Pair<AcousticEchoCanceler?, NoiseSuppressor?> {
        val aec = if (AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        val ns = if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        return aec to ns
    }

    /** Runs continuous hands-free VAD loop until coroutine is cancelled, calling [onUtterance] on every complete sentence. */
    suspend fun runContinuousVadLoop(
        context: Context,
        pace: VoiceTurnPace,
        initialAudio: FloatArray? = null,
        preferCommunication: Boolean = true,
        onReady: () -> Unit,
        onEnergy: (Float) -> Unit,
        onSpeechStateChange: (Boolean) -> Unit,
        onUtterance: (String, VoiceReason, Long) -> Unit,
        onError: (String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val recorder = create16kRecorder(preferCommunication)
        if (recorder == null) {
            withContext(Dispatchers.Main.immediate) { onError("无法初始化麦克风录音，请检查麦克风权限") }
            return@withContext
        }
        val (aec, ns) = attachAudioEffects(recorder.audioSessionId)
        val vad = AdaptivePcmUtteranceVad(pace = pace)
        var preview: Deferred<String>? = null
        val shortBuf = ShortArray(640) // 40ms @ 16kHz
        val floatBuf = FloatArray(640)
        var lastVoiceActive = false
        val previewInFlight = AtomicBoolean(false)

        fun startPreview() {
            if (!previewInFlight.compareAndSet(false, true)) return
            val audio = vad.snapshot()
            // 即使启动前被取消也要进入 finally，阻塞解码返回前不放行下一次预识别。
            @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
            preview = async(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
                try {
                    OnDeviceSenseVoiceRecognizer.transcribe(context, audio)?.text.orEmpty()
                } finally {
                    previewInFlight.set(false)
                }
            }
        }

        try {
            recorder.startRecording()
            withContext(Dispatchers.Main.immediate) { onReady() }
            var initialOffset = 0
            while (isActive) {
                val read = if (initialAudio != null && initialOffset + 640 <= initialAudio.size) {
                    initialAudio.copyInto(floatBuf, 0, initialOffset, initialOffset + 640)
                    initialOffset += 640
                    640
                } else {
                    val count = recorder.read(shortBuf, 0, shortBuf.size)
                    for (i in 0 until count) floatBuf[i] = shortBuf[i] / 32768f
                    count
                }
                if (read < 0) {
                    withContext(Dispatchers.Main.immediate) { onError("麦克风收音中断，请重新开始聆听") }
                    break
                }
                if (read == 0) {
                    delay(15L)
                    continue
                }
                val slice = if (read == floatBuf.size) floatBuf else floatBuf.copyOf(read)
                // 解码器刚释放时，先补发再判句尾，避免这一帧按普通阈值早切。
                val waitingForDecoder = preview == null && previewInFlight.get() && vad.shouldPreview
                if (!waitingForDecoder && preview == null && vad.shouldPreview) startPreview()
                val text = preview?.takeIf { it.isCompleted }?.await()
                val previewPending = (preview != null && text == null) || waitingForDecoder
                val (energy, utterance) = vad.processFrame(slice, text.orEmpty(), previewPending = previewPending)
                // 句尾静音期间预识别，续说即作废。未续说时直接复用，录音线程无需阻塞等待。
                if ((utterance == null && vad.silenceFrames == 0) || utterance?.reason == VoiceReason.max_duration) {
                    preview?.cancel()
                    preview = null
                } else if (vad.shouldPreview && preview == null) {
                    startPreview()
                }
                withContext(Dispatchers.Main.immediate) {
                    // 有效句尾同样会重置 VAD，门控须保留到转写提交。
                    if (utterance == null && vad.isCandidateOrSpeaking != lastVoiceActive) {
                        lastVoiceActive = vad.isCandidateOrSpeaking
                        onSpeechStateChange(lastVoiceActive)
                    }
                    onEnergy(energy)
                }
                if (utterance != null) {
                    runCatching { recorder.stop() }
                    val result = preview?.await() ?: OnDeviceSenseVoiceRecognizer.transcribe(context, utterance.samples)?.text.orEmpty()
                    withContext(Dispatchers.Main.immediate) {
                        onUtterance(result, utterance.reason, utterance.durationMs)
                    }
                    break
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            withContext(Dispatchers.Main.immediate) { onError("麦克风收音异常：${e.message ?: e.javaClass.simpleName}") }
        } finally {
            runCatching { recorder.stop() }
            runCatching { aec?.release() }
            runCatching { ns?.release() }
            runCatching { recorder.release() }
        }
    }
}
