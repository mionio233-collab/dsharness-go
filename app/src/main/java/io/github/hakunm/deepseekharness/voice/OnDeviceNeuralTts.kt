package io.github.hakunm.deepseekharness.voice

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsZipVoiceModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure on-device offline neural TTS & zero-shot voice cloning engine for Android,
 * powered by official `sherpa-onnx` v1.13.8 (100% iOS `OnDeviceVoiceEngine.swift` parity):
 * - **Kokoro Multi-Lang v1.1 INT8** (`177 MB`, Apache-2.0): 103 natural Chinese + English studio voices
 * - **ZipVoice Distill INT8** (`187 MB`, Apache-2.0): offline zero-shot Chinese + English voice cloning
 *   from any user-uploaded MP3 / WAV / M4A / FLAC reference audio.
 *
 * Zero Google Play Services required, zero cloud API Key required.
 */
enum class OnDeviceTtsPackId(val dirName: String) {
    KOKORO_ZH_EN("kokoro-zh-en-int8"),
    ZIPVOICE_ZH_EN("zipvoice-zh-en-int8"),
}

data class OnDevicePackFileSpec(
    val relativePath: String,
    val repoId: String = "",
    val remotePath: String = relativePath,
    val directUrl: String? = null,
    val bundledAssetPath: String? = null,
    val approxBytes: Long,
) {
    val minValidBytes: Long
        get() = if (approxBytes >= 100_000L) (approxBytes * 90L) / 100L else 1L

    fun candidateUrls(preferHfMirror: Boolean): List<Pair<String, String>> {
        if (!directUrl.isNullOrBlank()) {
            return listOf("GitHub Release" to directUrl)
        }
        if (repoId.isBlank()) return emptyList()
        val encoded = remotePath.split("/").joinToString("/") { it }
        val hfMirror = "HF-Mirror 国内镜像" to "https://hf-mirror.com/$repoId/resolve/main/$encoded"
        val huggingFace = "HuggingFace" to "https://huggingface.co/$repoId/resolve/main/$encoded"
        return if (preferHfMirror) listOf(hfMirror, huggingFace) else listOf(huggingFace, hfMirror)
    }
}

data class OnDeviceTtsPackSpec(
    val id: OnDeviceTtsPackId,
    val engine: TtsEngineKind,
    val nameZh: String,
    val subtitleZh: String,
    val sizeLabel: String,
    val totalBytes: Long,
    val supportsCloning: Boolean,
    val licenseId: String,
    val files: List<OnDevicePackFileSpec>,
)

object OnDeviceTtsPackCatalog {
    private const val KOKORO_REPO = "csukuangfj/kokoro-int8-multi-lang-v1_1"
    private const val ZIPVOICE_REPO = "k2-fsa/ZipVoice"

    private val espeakCoreFiles: List<OnDevicePackFileSpec> = listOf(
        OnDevicePackFileSpec("espeak-ng-data/phondata", repoId = KOKORO_REPO, approxBytes = 550_424L),
        OnDevicePackFileSpec("espeak-ng-data/phonindex", repoId = KOKORO_REPO, approxBytes = 39_074L),
        OnDevicePackFileSpec("espeak-ng-data/phontab", repoId = KOKORO_REPO, approxBytes = 55_796L),
        OnDevicePackFileSpec("espeak-ng-data/intonations", repoId = KOKORO_REPO, approxBytes = 2_040L),
        OnDevicePackFileSpec("espeak-ng-data/en_dict", repoId = KOKORO_REPO, approxBytes = 166_944L),
        OnDevicePackFileSpec("espeak-ng-data/cmn_dict", repoId = KOKORO_REPO, approxBytes = 1_560_000L),
        OnDevicePackFileSpec("espeak-ng-data/lang/gmw/en", repoId = KOKORO_REPO, approxBytes = 140L),
        OnDevicePackFileSpec("espeak-ng-data/lang/gmw/en-US", repoId = KOKORO_REPO, approxBytes = 257L),
    )

    val kokoroZhEn = OnDeviceTtsPackSpec(
        id = OnDeviceTtsPackId.KOKORO_ZH_EN,
        engine = TtsEngineKind.ON_DEVICE_KOKORO,
        nameZh = "Kokoro 中英 103 音色",
        subtitleZh = "177 MB · 极速自然中英神经人声 · 100 名中文播音员 + 3 英语声线 · 彻底告别安卓机械音",
        sizeLabel = "177 MB",
        totalBytes = 178_750_000L,
        supportsCloning = false,
        licenseId = "Apache-2.0",
        files = listOf(
            OnDevicePackFileSpec("model.int8.onnx", repoId = KOKORO_REPO, approxBytes = 114_261_456L),
            OnDevicePackFileSpec("voices.bin", repoId = KOKORO_REPO, approxBytes = 53_790_720L),
            OnDevicePackFileSpec("tokens.txt", repoId = KOKORO_REPO, approxBytes = 1_111L),
            OnDevicePackFileSpec("lexicon-us-en.txt", repoId = KOKORO_REPO, approxBytes = 5_956_885L),
            OnDevicePackFileSpec("lexicon-zh.txt", repoId = KOKORO_REPO, approxBytes = 2_119_465L),
            OnDevicePackFileSpec("date-zh.fst", repoId = KOKORO_REPO, approxBytes = 59_154L),
            OnDevicePackFileSpec("number-zh.fst", repoId = KOKORO_REPO, approxBytes = 64_482L),
            OnDevicePackFileSpec("phone-zh.fst", repoId = KOKORO_REPO, approxBytes = 88_630L),
        ) + espeakCoreFiles,
    )

    val zipVoiceZhEn = OnDeviceTtsPackSpec(
        id = OnDeviceTtsPackId.ZIPVOICE_ZH_EN,
        engine = TtsEngineKind.ON_DEVICE_ZIPVOICE,
        nameZh = "ZipVoice 中英零样本克隆",
        subtitleZh = "187 MB · 上传 MP3 / WAV / M4A 离线克隆任意中英音色 · 免 API Key · Apache-2.0",
        sizeLabel = "187 MB",
        totalBytes = 187_000_000L,
        supportsCloning = true,
        licenseId = "Apache-2.0",
        files = listOf(
            OnDevicePackFileSpec(
                relativePath = "text_encoder_int8.onnx",
                repoId = ZIPVOICE_REPO,
                remotePath = "zipvoice_distill/text_encoder_int8.onnx",
                approxBytes = 5_570_211L,
            ),
            OnDevicePackFileSpec(
                relativePath = "fm_decoder_int8.onnx",
                repoId = ZIPVOICE_REPO,
                remotePath = "zipvoice_distill/fm_decoder_int8.onnx",
                approxBytes = 124_657_100L,
            ),
            OnDevicePackFileSpec(
                relativePath = "tokens.txt",
                repoId = ZIPVOICE_REPO,
                remotePath = "zipvoice_distill/tokens.txt",
                approxBytes = 2_570L,
            ),
            OnDevicePackFileSpec(
                relativePath = "vocos_24khz.onnx",
                directUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models/vocos_24khz.onnx",
                approxBytes = 54_157_409L,
            ),
            OnDevicePackFileSpec(
                relativePath = "lexicon.txt",
                bundledAssetPath = "voice/zipvoice-lexicon.txt",
                approxBytes = 1_727_147L,
            ),
        ) + espeakCoreFiles,
    )

    val all: List<OnDeviceTtsPackSpec> = listOf(kokoroZhEn, zipVoiceZhEn)

    fun specFor(id: OnDeviceTtsPackId): OnDeviceTtsPackSpec = when (id) {
        OnDeviceTtsPackId.KOKORO_ZH_EN -> kokoroZhEn
        OnDeviceTtsPackId.ZIPVOICE_ZH_EN -> zipVoiceZhEn
    }

    fun packIdFor(engine: TtsEngineKind): OnDeviceTtsPackId? = when (engine) {
        TtsEngineKind.ON_DEVICE_KOKORO -> OnDeviceTtsPackId.KOKORO_ZH_EN
        TtsEngineKind.ON_DEVICE_ZIPVOICE -> OnDeviceTtsPackId.ZIPVOICE_ZH_EN
        else -> null
    }
}

sealed interface OnDevicePackInstallState {
    data object NotInstalled : OnDevicePackInstallState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val currentFileLabel: String,
        val mirrorLabel: String,
    ) : OnDevicePackInstallState {
        val percent: Int
            get() = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
    }
    data object Installed : OnDevicePackInstallState
    data class Failed(val message: String) : OnDevicePackInstallState
}

/**
 * Resumable multi-file downloader & integrity manager for Android on-device neural TTS packs
 * (Kokoro 103 voices + ZipVoice zero-shot cloning).
 */
object OnDeviceTtsPackManager {
    private const val TAG = "OnDeviceTtsPackMgr"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _states = MutableStateFlow<Map<OnDeviceTtsPackId, OnDevicePackInstallState>>(
        OnDeviceTtsPackId.entries.associateWith { OnDevicePackInstallState.NotInstalled },
    )
    val states: StateFlow<Map<OnDeviceTtsPackId, OnDevicePackInstallState>> = _states.asStateFlow()

    private val _preferHfMirror = MutableStateFlow(true)
    val preferHfMirror: StateFlow<Boolean> = _preferHfMirror.asStateFlow()

    private val activeJobs = ConcurrentHashMap<OnDeviceTtsPackId, Job>()

    fun setPreferHfMirror(prefer: Boolean) {
        _preferHfMirror.value = prefer
    }

    fun modelDir(context: Context, packId: OnDeviceTtsPackId): File =
        File(context.applicationContext.filesDir, "on_device_tts/${packId.dirName}")

    fun isInstalled(context: Context, packId: OnDeviceTtsPackId): Boolean {
        val spec = OnDeviceTtsPackCatalog.specFor(packId)
        val dir = modelDir(context, packId)
        return spec.files.all { fileSpec ->
            val f = File(dir, fileSpec.relativePath)
            f.isFile && f.length() >= fileSpec.minValidBytes
        }
    }

    fun isEngineReady(context: Context, engine: TtsEngineKind): Boolean {
        val packId = OnDeviceTtsPackCatalog.packIdFor(engine) ?: return false
        return isInstalled(context, packId)
    }

    fun refreshAll(context: Context) {
        val next = _states.value.toMutableMap()
        for (packId in OnDeviceTtsPackId.entries) {
            if (activeJobs[packId]?.isActive == true) continue
            next[packId] = if (isInstalled(context, packId)) {
                OnDevicePackInstallState.Installed
            } else {
                OnDevicePackInstallState.NotInstalled
            }
        }
        _states.value = next
    }

    private fun updateState(packId: OnDeviceTtsPackId, state: OnDevicePackInstallState) {
        _states.value = _states.value + (packId to state)
    }

    fun startDownload(
        context: Context,
        packId: OnDeviceTtsPackId,
        autoActivateIfSystem: Boolean = true,
    ) {
        val appCtx = context.applicationContext
        val spec = OnDeviceTtsPackCatalog.specFor(packId)
        if (isInstalled(appCtx, packId)) {
            updateState(packId, OnDevicePackInstallState.Installed)
            if (autoActivateIfSystem) activateIfSystemOrMatches(appCtx, spec)
            return
        }
        if (activeJobs[packId]?.isActive == true) return

        val job = scope.launch {
            val dir = modelDir(appCtx, packId).apply { mkdirs() }
            try {
                val totalExpected = spec.files.sumOf { it.approxBytes.coerceAtLeast(1024L) }
                var completedBytes = 0L

                for ((idx, fileSpec) in spec.files.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val target = File(dir, fileSpec.relativePath)
                    target.parentFile?.mkdirs()

                    // Resumable: skip files already downloaded and valid
                    if (target.isFile && target.length() >= fileSpec.minValidBytes) {
                        completedBytes += target.length().coerceAtLeast(fileSpec.approxBytes)
                        updateState(
                            packId,
                            OnDevicePackInstallState.Downloading(
                                downloadedBytes = completedBytes.coerceAtMost(totalExpected),
                                totalBytes = totalExpected,
                                currentFileLabel = "${idx + 1}/${spec.files.size} ${target.name}",
                                mirrorLabel = if (_preferHfMirror.value) "HF-Mirror 国内镜像" else "HuggingFace",
                            ),
                        )
                        continue
                    }

                    // 1. Copy bundled Apache-2.0 asset (e.g. ZipVoice lexicon.txt)
                    val assetPath = fileSpec.bundledAssetPath
                    if (!assetPath.isNullOrBlank()) {
                        updateState(
                            packId,
                            OnDevicePackInstallState.Downloading(
                                downloadedBytes = completedBytes,
                                totalBytes = totalExpected,
                                currentFileLabel = "${idx + 1}/${spec.files.size} ${target.name}",
                                mirrorLabel = "内置词典",
                            ),
                        )
                        val tmp = File(target.parentFile, "${target.name}.part")
                        appCtx.assets.open(assetPath).use { input ->
                            FileOutputStream(tmp).use { output ->
                                input.copyTo(output)
                            }
                        }
                        if (target.exists()) target.delete()
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                        completedBytes += target.length().coerceAtLeast(fileSpec.approxBytes)
                        continue
                    }

                    // 2. Remote resumable HTTP download with mirror fallback
                    downloadFileWithFallback(
                        packId = packId,
                        fileSpec = fileSpec,
                        target = target,
                        fileProgressLabel = "${idx + 1}/${spec.files.size} ${target.name}",
                        completedBefore = completedBytes,
                        totalBytes = totalExpected,
                    )
                    completedBytes += target.length().coerceAtLeast(fileSpec.approxBytes)
                }

                if (isInstalled(appCtx, packId)) {
                    updateState(packId, OnDevicePackInstallState.Installed)
                    if (autoActivateIfSystem) activateIfSystemOrMatches(appCtx, spec)
                    OnDeviceNeuralTtsEngine.warmUpIfInstalled(appCtx, spec.engine)
                } else {
                    updateState(packId, OnDevicePackInstallState.Failed("语音包文件完整性校验未通过，请重试"))
                }
            } catch (ce: CancellationException) {
                updateState(
                    packId,
                    if (isInstalled(appCtx, packId)) OnDevicePackInstallState.Installed else OnDevicePackInstallState.NotInstalled,
                )
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "Download failed for $packId", e)
                updateState(
                    packId,
                    OnDevicePackInstallState.Failed(e.message?.takeIf { it.isNotBlank() } ?: "下载失败，请检查网络"),
                )
            } finally {
                activeJobs.remove(packId)
            }
        }
        activeJobs[packId] = job
    }

    private fun activateIfSystemOrMatches(context: Context, spec: OnDeviceTtsPackSpec) {
        val store = LiveVoiceSettingsStore.get(context)
        if (store.current.ttsEngine == TtsEngineKind.SYSTEM && spec.engine == TtsEngineKind.ON_DEVICE_KOKORO) {
            store.update { it.copy(ttsEngine = TtsEngineKind.ON_DEVICE_KOKORO) }
        }
    }

    fun cancelDownload(context: Context, packId: OnDeviceTtsPackId) {
        activeJobs.remove(packId)?.cancel()
        updateState(
            packId,
            if (isInstalled(context, packId)) OnDevicePackInstallState.Installed else OnDevicePackInstallState.NotInstalled,
        )
    }

    fun deletePack(context: Context, packId: OnDeviceTtsPackId) {
        activeJobs.remove(packId)?.cancel()
        OnDeviceNeuralTtsEngine.release()
        runCatching { modelDir(context, packId).deleteRecursively() }
        updateState(packId, OnDevicePackInstallState.NotInstalled)
        val spec = OnDeviceTtsPackCatalog.specFor(packId)
        val store = LiveVoiceSettingsStore.get(context)
        if (store.current.ttsEngine == spec.engine) {
            val fallback = if (spec.engine != TtsEngineKind.ON_DEVICE_KOKORO && isInstalled(context, OnDeviceTtsPackId.KOKORO_ZH_EN)) {
                TtsEngineKind.ON_DEVICE_KOKORO
            } else {
                TtsEngineKind.SYSTEM
            }
            store.update { it.copy(ttsEngine = fallback) }
        }
    }

    private suspend fun downloadFileWithFallback(
        packId: OnDeviceTtsPackId,
        fileSpec: OnDevicePackFileSpec,
        target: File,
        fileProgressLabel: String,
        completedBefore: Long,
        totalBytes: Long,
    ) {
        val part = File(target.parentFile, "${target.name}.part")
        var lastError: Throwable? = null
        val urls = fileSpec.candidateUrls(_preferHfMirror.value)

        for ((mirrorLabel, url) in urls) {
            currentCoroutineContext().ensureActive()
            try {
                var existing = if (part.isFile) part.length() else 0L
                if (existing > fileSpec.approxBytes + 1_048_576L) {
                    part.delete()
                    existing = 0L
                }
                updateState(
                    packId,
                    OnDevicePackInstallState.Downloading(
                        downloadedBytes = (completedBefore + existing).coerceAtMost(totalBytes),
                        totalBytes = totalBytes,
                        currentFileLabel = fileProgressLabel,
                        mirrorLabel = mirrorLabel,
                    ),
                )

                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "DSHarnessGo-Android/1.2.0")
                if (existing > 0L) {
                    reqBuilder.header("Range", "bytes=$existing-")
                }

                http.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        if (resp.code == 416) part.delete()
                        throw IllegalStateException("HTTP ${resp.code} ($mirrorLabel)")
                    }
                    val body = resp.body ?: throw IllegalStateException("响应为空 ($mirrorLabel)")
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
                                updateState(
                                    packId,
                                    OnDevicePackInstallState.Downloading(
                                        downloadedBytes = (completedBefore + written).coerceAtMost(totalBytes),
                                        totalBytes = totalBytes,
                                        currentFileLabel = fileProgressLabel,
                                        mirrorLabel = mirrorLabel,
                                    ),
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
                    return
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Mirror $mirrorLabel failed for ${fileSpec.relativePath}: ${e.message}")
            }
        }
        throw lastError ?: IllegalStateException("所有镜像源均下载失败")
    }
}

/**
 * Decodes any Android-supported reference audio file (MP3, WAV, M4A, AAC, FLAC, OGG) into clean
 * 24 kHz mono Float32 PCM (`-1f..1f`), trimmed to at most `maxSeconds`, ready for ZipVoice zero-shot cloning.
 */
object AudioReferenceDecoder {
    const val TARGET_SAMPLE_RATE = 24_000

    fun decodeToMono24kFloat(file: File, maxSeconds: Double = 12.0): FloatArray? {
        if (!file.isFile || file.length() <= 44L) return null
        // Fast-path for standard 16-bit PCM WAV
        if (file.extension.equals("wav", ignoreCase = true)) {
            decodeWavFast(file, maxSeconds)?.let { return trimLeadingAndTrailingSilence(it, TARGET_SAMPLE_RATE) }
        }
        val decoded = decodeViaMediaCodec(file, maxSeconds) ?: return null
        if (decoded.size < TARGET_SAMPLE_RATE / 2) return null
        return trimLeadingAndTrailingSilence(decoded, TARGET_SAMPLE_RATE)
    }

    fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate <= 0 || dstRate <= 0 || srcRate == dstRate) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = ((input.size / ratio).toInt()).coerceAtLeast(1)
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt().coerceIn(0, input.lastIndex)
            val next = (idx + 1).coerceAtMost(input.lastIndex)
            val frac = (pos - idx).toFloat()
            out[i] = input[idx] * (1f - frac) + input[next] * frac
        }
        return out
    }

    private fun decodeWavFast(file: File, maxSeconds: Double): FloatArray? = runCatching {
        val bytes = file.readBytes()
        if (bytes.size < 44) return null
        if (String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var channels = 1
        var rate = 0
        var bits = 16
        while (offset + 8 <= bytes.size) {
            val tag = String(bytes, offset, 4)
            val size = bb.getInt(offset + 4)
            if (tag == "fmt " && offset + 24 <= bytes.size) {
                channels = bb.getShort(offset + 10).toInt()
                rate = bb.getInt(offset + 12)
                bits = bb.getShort(offset + 22).toInt()
            } else if (tag == "data" && rate > 0 && bits == 16 && channels in 1..2) {
                val start = offset + 8
                val avail = (bytes.size - start).coerceAtMost(if (size > 0) size else bytes.size - start)
                val frameBytes = 2 * channels
                val maxFrames = (rate * maxSeconds).toInt()
                val frames = (avail / frameBytes).coerceAtMost(maxFrames)
                if (frames <= 0) return null
                val mono = FloatArray(frames)
                var p = start
                for (i in 0 until frames) {
                    val sample = if (channels == 1) {
                        bb.getShort(p) / 32768f
                    } else {
                        ((bb.getShort(p).toInt() + bb.getShort(p + 2).toInt()) * 0.5f) / 32768f
                    }
                    mono[i] = sample
                    p += frameBytes
                }
                return resampleLinear(mono, rate, TARGET_SAMPLE_RATE)
            }
            if (size < 0) break
            offset += 8 + size + (size and 1)
        }
        null
    }.getOrNull()

    private fun decodeViaMediaCodec(file: File, maxSeconds: Double): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val maxSrcSamples = (srcRate * (maxSeconds + 1.0)).toInt()
            val collected = ArrayList<Float>(min(maxSrcSamples, 240_000))
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone && collected.size < maxSrcSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (buf != null) extractor.readSampleData(buf, 0) else -1
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val shorts = ShortArray(shortBuf.remaining())
                            shortBuf.get(shorts)
                            var i = 0
                            while (i + channels <= shorts.size && collected.size < maxSrcSamples) {
                                var sum = 0f
                                for (c in 0 until channels) sum += shorts[i + c] / 32768f
                                collected.add(sum / channels)
                                i += channels
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                }
            }
            val mono = FloatArray(collected.size) { collected[it] }
            resampleLinear(mono, srcRate, TARGET_SAMPLE_RATE)
        } catch (e: Exception) {
            Log.w("AudioRefDecoder", "Failed decoding ${file.name}: ${e.message}")
            null
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }
    }

    internal fun trimLeadingAndTrailingSilence(samples: FloatArray, sampleRate: Int): FloatArray {
        if (samples.size <= sampleRate / 2) return samples
        val win = (sampleRate / 20).coerceAtLeast(1) // 50ms
        var start = 0
        var idx = 0
        while (idx + win <= samples.size) {
            var sq = 0.0
            for (j in idx until idx + win) sq += samples[j] * samples[j]
            if (sqrt(sq / win) > 0.014) {
                start = (idx - sampleRate / 12).coerceAtLeast(0)
                break
            }
            idx += win
        }
        var end = samples.size
        var tail = samples.size - win
        while (tail > start + sampleRate / 2) {
            var sq = 0.0
            for (j in tail until tail + win) sq += samples[j] * samples[j]
            if (sqrt(sq / win) > 0.012) {
                end = (tail + win + sampleRate / 12).coerceAtMost(samples.size)
                break
            }
            tail -= win
        }
        val out = samples.copyOfRange(start, end)
        val fadeLen = min(sampleRate / 40, out.size / 4)
        if (fadeLen > 1) {
            val base = out.size - fadeLen
            for (i in 0 until fadeLen) {
                val t = i.toFloat() / (fadeLen - 1)
                out[base + i] *= (0.5f * (1f + cos(Math.PI * t).toFloat()))
            }
        }
        return out
    }
}

data class SynthesizedPcmAudio(
    val samples: ShortArray,
    val sampleRate: Int,
    val elapsedMs: Long,
)

/**
 * Resident, serialized, cooperatively-cancellable on-device neural TTS engine powered by `sherpa-onnx` `OfflineTts`.
 * Supports Kokoro Multi-Lang v1.1 INT8 (103 zh/en voices) and ZipVoice Distill INT8 (zero-shot voice cloning).
 */
object OnDeviceNeuralTtsEngine {
    private const val TAG = "OnDeviceNeuralTts"
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "dsh-ondevice-tts").apply { isDaemon = true }
    }
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idleUnloadJob: Job? = null

    @Volatile
    private var activeCancelFlag: AtomicBoolean? = null

    @Volatile
    private var ttsHandle: OfflineTts? = null
    @Volatile
    private var loadedKey: String? = null

    // Explicit named Function1 class so Kotlin 2.x / D8 always emits concrete `invoke([F)Ljava/lang/Integer;`
    // required by libsherpa-onnx-jni.so (`GetMethodID(cls, "invoke", "([F)Ljava/lang/Integer;")`).
    internal class TtsCancelCallback(private val cancelled: AtomicBoolean) : (FloatArray) -> Int {
        override fun invoke(samples: FloatArray): Int = if (cancelled.get()) 0 else 1
    }

    // Bounded LRU cache of decoded 24k reference PCM & auto-transcribed prompt by path+mtime
    private data class CachedRef(val samples24k: FloatArray, val transcript: String)
    private val refCacheLock = Any()
    private val refCache = android.util.LruCache<String, CachedRef>(4)

    fun cancelCurrentSynthesis() {
        activeCancelFlag?.set(true)
    }

    fun invalidateCachedVoiceRef(path: String?) {
        if (path.isNullOrBlank()) return
        synchronized(refCacheLock) {
            refCache.snapshot().keys.filter { it.startsWith("$path::") }.forEach { refCache.remove(it) }
        }
    }

    fun warmUpIfInstalled(context: Context, engine: TtsEngineKind) {
        val appCtx = context.applicationContext
        val packId = OnDeviceTtsPackCatalog.packIdFor(engine) ?: return
        if (!OnDeviceTtsPackManager.isInstalled(appCtx, packId)) return
        val dir = OnDeviceTtsPackManager.modelDir(appCtx, packId)
        worker.execute {
            idleUnloadJob?.cancel()
            when (engine) {
                TtsEngineKind.ON_DEVICE_KOKORO -> ensureKokoroLoaded(dir)
                TtsEngineKind.ON_DEVICE_ZIPVOICE -> ensureZipVoiceLoaded(dir)
                else -> Unit
            }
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
        cancelCurrentSynthesis()
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        worker.execute {
            runCatching { ttsHandle?.release() }
            ttsHandle = null
            loadedKey = null
        }
    }

    suspend fun synthesize(
        context: Context,
        engine: TtsEngineKind,
        text: String,
        voice: VoiceProfile,
        speed: Float,
    ): Result<SynthesizedPcmAudio> {
        val cleanText = LiveEmotionCue.stripCues(text).trim()
        if (cleanText.isEmpty()) return Result.failure(IllegalArgumentException("文本为空"))
        val appCtx = context.applicationContext
        val packId = OnDeviceTtsPackCatalog.packIdFor(engine)
            ?: return Result.failure(IllegalArgumentException("非本机离线引擎"))
        if (!OnDeviceTtsPackManager.isInstalled(appCtx, packId)) {
            return Result.failure(IllegalStateException("本机语音包尚未下载"))
        }
        val modelDir = OnDeviceTtsPackManager.modelDir(appCtx, packId)

        // Prepare reference audio + transcript off-worker if ZipVoice is requested
        var zipRef: CachedRef? = null
        if (engine == TtsEngineKind.ON_DEVICE_ZIPVOICE) {
            val refPath = voice.referenceAudioPath
            if (refPath.isNullOrBlank()) {
                return Result.failure(IllegalStateException("ZipVoice 克隆需要先选择带参考音频的自定义音色"))
            }
            val refFile = File(refPath)
            if (!refFile.isFile) {
                return Result.failure(IllegalStateException("参考音频文件不存在"))
            }
            val key = "${refFile.absolutePath}::${refFile.length()}::${refFile.lastModified()}::${voice.referenceTranscript.orEmpty()}"
            zipRef = synchronized(refCacheLock) { refCache.get(key) } ?: withContext(Dispatchers.IO) {
                val pcm24k = AudioReferenceDecoder.decodeToMono24kFloat(refFile, maxSeconds = 12.0)
                    ?: return@withContext null
                var promptText = voice.referenceTranscript?.trim().orEmpty()
                if (promptText.isEmpty() && SenseVoiceModelManager.isInstalled(appCtx)) {
                    val pcm16k = AudioReferenceDecoder.resampleLinear(pcm24k, AudioReferenceDecoder.TARGET_SAMPLE_RATE, 16_000)
                    promptText = OnDeviceSenseVoiceRecognizer.transcribe(appCtx, pcm16k)?.text.orEmpty()
                }
                if (promptText.isEmpty()) {
                    promptText = "你好，这是一段自然清晰的参考语音。"
                }
                CachedRef(pcm24k, promptText).also { synchronized(refCacheLock) { refCache.put(key, it) } }
            }
            if (zipRef == null) {
                return Result.failure(IllegalStateException("参考音频解码失败，请重新上传 MP3 / WAV / M4A"))
            }
        }

        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag

        return withContext(Dispatchers.IO) {
            val future = worker.submit<Result<SynthesizedPcmAudio>> {
                idleUnloadJob?.cancel()
                if (cancelFlag.get()) return@submit Result.failure(CancellationException("cancelled"))
                try {
                    val startNs = System.nanoTime()
                    val generated = when (engine) {
                        TtsEngineKind.ON_DEVICE_KOKORO -> {
                            val tts = ensureKokoroLoaded(modelDir)
                                ?: return@submit Result.failure(IllegalStateException("Kokoro 模型初始化失败"))
                            val clampedSpeed = (speed * voice.rateMultiplier).coerceIn(0.75f, 1.38f)
                            val genCfg = GenerationConfig(
                                silenceScale = 0.18f,
                                speed = clampedSpeed,
                                sid = voice.kokoroSpeakerId.coerceIn(0, (tts.numSpeakers() - 1).coerceAtLeast(0)),
                            )
                            tts.generateWithConfigAndCallback(cleanText, genCfg, TtsCancelCallback(cancelFlag))
                        }
                        TtsEngineKind.ON_DEVICE_ZIPVOICE -> {
                            val tts = ensureZipVoiceLoaded(modelDir)
                                ?: return@submit Result.failure(IllegalStateException("ZipVoice 模型初始化失败"))
                            val ref = zipRef!!
                            val clampedSpeed = (speed * voice.rateMultiplier).coerceIn(0.80f, 1.30f)
                            val genCfg = GenerationConfig(
                                silenceScale = 0.18f,
                                speed = clampedSpeed,
                                sid = 0,
                                referenceAudio = ref.samples24k,
                                referenceSampleRate = AudioReferenceDecoder.TARGET_SAMPLE_RATE,
                                referenceText = ref.transcript,
                                numSteps = 8,
                            )
                            tts.generateWithConfigAndCallback(cleanText, genCfg, TtsCancelCallback(cancelFlag))
                        }
                        else -> return@submit Result.failure(IllegalArgumentException("unsupported"))
                    }

                    if (cancelFlag.get()) {
                        return@submit Result.failure(CancellationException("cancelled"))
                    }
                    val floats = generated.samples
                    val sr = generated.sampleRate.takeIf { it > 0 } ?: 24_000
                    if (floats.isEmpty()) {
                        return@submit Result.failure(IllegalStateException("本机 TTS 返回空音频"))
                    }
                    val pcm16 = floatToTrimmedPcm16(floats, sr)
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    Log.i(TAG, "${engine.shortLabelZh} synthesized ${pcm16.size * 1000 / sr}ms audio in ${elapsedMs}ms (sr=$sr)")
                    Result.success(SynthesizedPcmAudio(pcm16, sr, elapsedMs))
                } catch (ce: CancellationException) {
                    Result.failure(ce)
                } catch (e: Exception) {
                    Log.w(TAG, "On-device TTS synthesis error", e)
                    Result.failure(e)
                }
            }
            try {
                future.get()
            } catch (e: CancellationException) {
                cancelFlag.set(true)
                future.cancel(true)
                throw e
            } catch (e: InterruptedException) {
                cancelFlag.set(true)
                future.cancel(true)
                Result.failure(CancellationException("interrupted"))
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                if (activeCancelFlag === cancelFlag) {
                    activeCancelFlag = null
                }
            }
        }
    }

    private fun ensureKokoroLoaded(dir: File): OfflineTts? {
        val key = "kokoro::${dir.absolutePath}"
        if (loadedKey == key && ttsHandle != null) return ttsHandle
        runCatching { ttsHandle?.release() }
        ttsHandle = null
        loadedKey = null

        val modelPath = File(dir, "model.int8.onnx").absolutePath
        val voicesPath = File(dir, "voices.bin").absolutePath
        val tokensPath = File(dir, "tokens.txt").absolutePath
        val dataDirPath = File(dir, "espeak-ng-data").absolutePath
        val lexicons = listOf("lexicon-us-en.txt", "lexicon-zh.txt")
            .map { File(dir, it) }
            .filter { it.isFile }
            .joinToString(",") { it.absolutePath }
        val ruleFsts = listOf("date-zh.fst", "number-zh.fst", "phone-zh.fst")
            .map { File(dir, it) }
            .filter { it.isFile }
            .joinToString(",") { it.absolutePath }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        return runCatching {
            val cfg = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = modelPath,
                        voices = voicesPath,
                        tokens = tokensPath,
                        dataDir = dataDirPath,
                        lexicon = lexicons,
                        lengthScale = 1.0f,
                    ),
                    numThreads = threads,
                    debug = false,
                    provider = "cpu",
                ),
                ruleFsts = ruleFsts,
                maxNumSentences = 1,
                silenceScale = 0.18f,
            )
            OfflineTts(assetManager = null, config = cfg).also {
                ttsHandle = it
                loadedKey = key
                Log.i(TAG, "Loaded Kokoro INT8 ($threads threads, ${it.numSpeakers()} speakers, sr=${it.sampleRate()})")
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to load Kokoro INT8", err)
        }.getOrNull()
    }

    private fun ensureZipVoiceLoaded(dir: File): OfflineTts? {
        val key = "zipvoice::${dir.absolutePath}"
        if (loadedKey == key && ttsHandle != null) return ttsHandle
        runCatching { ttsHandle?.release() }
        ttsHandle = null
        loadedKey = null

        val encoderPath = File(dir, "text_encoder_int8.onnx").absolutePath
        val decoderPath = File(dir, "fm_decoder_int8.onnx").absolutePath
        val vocoderPath = File(dir, "vocos_24khz.onnx").absolutePath
        val tokensPath = File(dir, "tokens.txt").absolutePath
        val lexiconPath = File(dir, "lexicon.txt").absolutePath
        val dataDirPath = File(dir, "espeak-ng-data").absolutePath
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        return runCatching {
            val cfg = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    zipvoice = OfflineTtsZipVoiceModelConfig(
                        tokens = tokensPath,
                        encoder = encoderPath,
                        decoder = decoderPath,
                        vocoder = vocoderPath,
                        dataDir = dataDirPath,
                        lexicon = lexiconPath,
                        featScale = 0.1f,
                        tShift = 0.5f,
                        targetRms = 0.1f,
                        guidanceScale = 1.0f,
                    ),
                    numThreads = threads,
                    debug = false,
                    provider = "cpu",
                ),
                maxNumSentences = 1,
                silenceScale = 0.18f,
            )
            OfflineTts(assetManager = null, config = cfg).also {
                ttsHandle = it
                loadedKey = key
                Log.i(TAG, "Loaded ZipVoice Distill INT8 ($threads threads, sr=${it.sampleRate()})")
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to load ZipVoice INT8", err)
        }.getOrNull()
    }

    internal fun floatToTrimmedPcm16(floats: FloatArray, sampleRate: Int): ShortArray {
        val raw = ShortArray(floats.size) { i ->
            val v = floats[i].coerceIn(-1f, 1f)
            (v * 32767f).toInt().toShort()
        }
        return PcmAudioTools.trimSilenceAndFade(raw, sampleRate)
    }
}
