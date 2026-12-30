package io.github.hakunm.deepseekharness.local

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * 模型下载源。每个目录模型都有官方源（Hugging Face），以及至少一个中国大陆可用的源：
 * - [ModelScope]：魔搭社区，国内 CDN，文件经核对与官方逐字节一致（见 [ModelSourceRegistry]）。
 * - [Mirror]：hf-mirror.com，Hugging Face 的国内镜像，覆盖所有仓库。
 *
 * 枚举名会持久化到 SharedPreferences，请勿改名（旧版本只有 HuggingFace / Mirror）。
 */
enum class ModelDownloadSource(
    /** 完整名称，用于说明文字。 */
    val label: String,
    /** 短名称，用于分段按钮与状态行。 */
    val shortLabel: String,
    /** true = 官方源；false = 适配中国大陆网络的源。 */
    val official: Boolean,
) {
    HuggingFace("Hugging Face 官方", "HF 官方", true),
    ModelScope("魔搭 ModelScope（国内）", "魔搭", false),
    Mirror("HF-Mirror 镜像（国内）", "HF 镜像", false),
    ;

    companion object {
        /** 首选源失败后的兜底顺序：国内 CDN 优先，最后回到官方源。 */
        val fallbackOrder = listOf(ModelScope, Mirror, HuggingFace)

        /** 设置页的展示顺序与默认值（国内用户居多，默认魔搭）。 */
        val pickerOrder = listOf(ModelScope, Mirror, HuggingFace)
        val Default = ModelScope

        fun fromName(name: String?): ModelDownloadSource =
            entries.firstOrNull { it.name == name } ?: Default
    }
}

/** 单个下载任务的状态。 */
sealed interface DownloadState {
    data class Running(
        val downloaded: Long,
        val total: Long,
        /** 当前正在使用的下载源；校验阶段同样保留。 */
        val source: ModelDownloadSource? = null,
        /** 正在做 SHA-256 校验（大文件需要几秒到几十秒）。 */
        val verifying: Boolean = false,
    ) : DownloadState {
        val percent: Int get() = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else 0
    }
    data class Failed(val message: String) : DownloadState
}

/**
 * 预置模型下载器：进程级单例，下载在后台继续，不受界面销毁影响。
 *
 * 特性：
 * - 先写入 `<file>.gguf.part`，完成后校验字节数与 SHA-256 再改名为正式文件，避免半成品被当成可用模型。
 * - 支持断点续传（HTTP Range）：网络中断后再次点「继续下载」从断点接着下，且沿用原来的下载源。
 * - 多源自动兜底：首选源连不上（还没下到任何数据）时，自动依次尝试该模型的其他源。
 * - 下载期间定期刷新进度；完成后自动登记进 [LocalModelStore]。
 */
object ModelDownloader {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()
    private val discardJobs = mutableMapOf<String, Job>()
    private val locks = mutableMapOf<String, Mutex>()

    data class CacheClearResult(
        val removed: Int,
        val skippedActive: Int,
        val failed: Int,
    )

    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val states: StateFlow<Map<String, DownloadState>> = _states

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** 本次尝试失败。[progressed] 为 true 表示已经写入了新数据，此时保留分片、不切换源。 */
    private class AttemptFailure(message: String, val progressed: Boolean) : Exception(message)

    /** 与下载源无关的失败（如存储空间不足），换源也无济于事。 */
    private class FatalFailure(message: String) : Exception(message)

    fun isRunning(id: String): Boolean = synchronized(jobs) { jobs[id]?.isActive == true }

    /** 已下载的字节数（用于显示「继续下载」进度）。 */
    fun partialBytes(context: Context, model: CatalogModel): Long =
        LocalModelStore(context).partialFile(model.storageFileName).takeIf { it.isFile }?.length() ?: 0L

    /** 未完成分片所属的下载源；没有分片或来源未知时返回 null。 */
    fun partialSource(context: Context, model: CatalogModel): ModelDownloadSource? {
        val part = LocalModelStore(context).partialFile(model.storageFileName)
        val sourceFile = File(part.path + ".source")
        if (!part.isFile || part.length() == 0L || !sourceFile.isFile) return null
        val url = runCatching { sourceFile.readText() }.getOrNull() ?: return null
        return model.sources.firstOrNull { model.urlFor(it) == url }
    }

    /** 开始或继续下载。已在下载中则忽略。[preferred] 是用户首选的下载源。 */
    fun start(context: Context, model: CatalogModel, preferred: ModelDownloadSource) {
        model.unavailableReason?.let { reason ->
            _states.update { it + (model.id to DownloadState.Failed(reason)) }
            return
        }
        synchronized(jobs) {
            if (isRunning(model.id)) return
            val lock = locks.getOrPut(model.id) { Mutex() }
            val appContext = context.applicationContext
            val job = scope.launch(start = CoroutineStart.LAZY) {
                lock.withLock { run(appContext, model, preferred) }
            }
            jobs[model.id] = job
            job.start()
        }
    }

    /** 取消下载，保留 .part 文件以便续传。 */
    fun cancel(id: String) {
        synchronized(jobs) { jobs[id]?.cancel() }
        _states.update { it - id }
    }

    /** 取消并丢弃已下载的分片。 */
    fun discard(context: Context, model: CatalogModel) {
        synchronized(jobs) {
            jobs[model.id]?.cancel()
            discardJobs[model.id]?.cancel()
            val lock = locks.getOrPut(model.id) { Mutex() }
            val appContext = context.applicationContext
            val job = scope.launch(start = CoroutineStart.LAZY) {
                lock.withLock {
                    val part = LocalModelStore(appContext).partialFile(model.storageFileName)
                    part.delete()
                    File(part.path + ".source").delete()
                    model.imageCompanions.forEach {
                        val compFile = LocalImageModelCatalog.companionFile(appContext, model, it)
                        compFile.delete()
                        File(compFile.path + ".part").delete()
                        File(compFile.path + ".part.source").delete()
                    }
                    _states.update { it - model.id }
                }
            }
            discardJobs[model.id] = job
            job.invokeOnCompletion { synchronized(jobs) { if (discardJobs[model.id] === job) discardJobs.remove(model.id) } }
            job.start()
        }
    }

    /** 清除失败状态（用于界面重试前复位）。 */
    fun clearState(id: String) {
        if (!isRunning(id)) _states.update { it - id }
    }

    /** Clear all non-active `.part` files (catalog main, SDXL companions, and orphans), never touching active downloads. */
    suspend fun clearPausedCacheDetailed(context: Context): CacheClearResult = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val store = LocalModelStore(appContext)
        val catalog = (LocalModelCatalog.models + LocalVisionCatalog.projectors + LocalImageModelCatalog.models)
            .distinctBy { it.storageFileName }

        // Build exact set of currently active main + companion `.part` canonical paths
        val activePartPaths = linkedSetOf<String>()
        val activeModels = catalog.filter { model ->
            val lock = synchronized(jobs) { locks.getOrPut(model.id) { Mutex() } }
            isRunning(model.id) || lock.isLocked
        }
        for (model in activeModels) {
            runCatching { store.partialFile(model.storageFileName).canonicalPath }.getOrNull()?.let { activePartPaths += it }
            for (comp in model.imageCompanions) {
                val compPart = File(LocalImageModelCatalog.companionFile(appContext, model, comp).path + ".part")
                runCatching { compPart.canonicalPath }.getOrNull()?.let { activePartPaths += it }
            }
        }

        val dir = store.modelsDir
        if (!dir.isDirectory) return@withContext CacheClearResult(0, 0, 0)

        var removed = 0
        var skippedActive = 0
        var failed = 0
        val partFiles = dir.listFiles { f -> f.isFile && f.name.endsWith(".part") }.orEmpty()
        for (part in partFiles) {
            val canonical = runCatching { part.canonicalPath }.getOrDefault(part.absolutePath)
            if (canonical in activePartPaths) {
                skippedActive++
                continue
            }
            val ownerModel = catalog.firstOrNull {
                store.partialFile(it.storageFileName).name == part.name ||
                    it.imageCompanions.any { c -> File(LocalImageModelCatalog.companionFile(appContext, it, c).path + ".part").name == part.name }
            }
            if (ownerModel != null) {
                val lock = synchronized(jobs) { locks.getOrPut(ownerModel.id) { Mutex() } }
                if (isRunning(ownerModel.id) || !lock.tryLock()) {
                    skippedActive++
                    continue
                }
                try {
                    if (isRunning(ownerModel.id)) {
                        skippedActive++
                    } else if (!part.exists() || part.delete()) {
                        File(part.path + ".source").delete()
                        _states.update { it - ownerModel.id }
                        removed++
                    } else {
                        failed++
                    }
                } finally {
                    lock.unlock()
                }
            } else {
                // Orphan `.part` file from removed catalog entries or stale manual downloads
                if (part.delete()) {
                    File(part.path + ".source").delete()
                    removed++
                } else {
                    failed++
                }
            }
        }
        CacheClearResult(removed = removed, skippedActive = skippedActive, failed = failed)
    }

    /** Clear only non-active paused fragments, never installed files or active downloads. */
    suspend fun clearPausedCache(context: Context): Int = clearPausedCacheDetailed(context).removed

    private suspend fun run(context: Context, model: CatalogModel, preferred: ModelDownloadSource) {
        val store = LocalModelStore(context)
        val dir = store.modelsDir.apply { mkdirs() }
        val part = store.partialFile(model.storageFileName)
        val target = File(dir, model.storageFileName)
        val sourceFile = File(part.path + ".source")
        val currentJob = currentCoroutineContext()[Job]
        try {
            if (model.isImageModel && model.imageCompanions.isNotEmpty() &&
                target.isFile && target.length() == model.sizeBytes) {
                downloadImageCompanions(context, model, preferred)
                _states.update { it - model.id }
                return
            }
            // 有未完成分片时先沿用它的来源续传，避免换源导致已下载的数据作废。
            val resume = partialSource(context, model)
            val order = model.downloadOrder(preferred).let { if (resume != null) listOf(resume) + (it - resume) else it }
            val errors = mutableListOf<String>()
            for (source in order) {
                currentCoroutineContext().ensureActive()
                try {
                    downloadFrom(model, source, dir, part, sourceFile)
                    verify(model, source, part)
                    currentCoroutineContext().ensureActive()
                    if (target.exists() && target.isDirectory) {
                        throw FatalFailure("目标位置存在同名目录「${target.name}」，拒绝覆盖")
                    }
                    try {
                        SafeFileImporter.moveAtomically(part, target)
                    } catch (moveErr: Exception) {
                        throw FatalFailure("无法原子替换模型文件（原文件已完整保留）：${moveErr.message ?: moveErr.javaClass.simpleName}")
                    }
                    sourceFile.delete()
                    if (!model.isProjector && !model.isImageModel) store.add(
                        path = target.absolutePath,
                        name = "${model.name} · ${model.quantization}",
                        contextSize = 4096,
                        template = model.template,
                        catalogId = model.id,
                    )
                    downloadImageCompanions(context, model, preferred)
                    _states.update { it - model.id }
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    errors += "${source.shortLabel}：${e.message ?: e.javaClass.simpleName}"
                    // 已经下了一部分：保留分片，让用户点「继续下载」从断点续传，而不是换源从头再来。
                    if (e is FatalFailure || (e is AttemptFailure && e.progressed)) break
                }
            }
            _states.update { it + (model.id to DownloadState.Failed(errors.joinToString("；"))) }
        } catch (e: CancellationException) {
            _states.update { it - model.id }
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _states.update { it + (model.id to DownloadState.Failed(e.message ?: e.javaClass.simpleName)) }
        } finally {
            synchronized(jobs) { if (jobs[model.id] === currentJob) jobs.remove(model.id) }
        }
    }

    /** 从 [source] 下载到 [part]；成功返回时 [part] 的字节数等于目录登记值。 */
    private suspend fun downloadFrom(
        model: CatalogModel,
        source: ModelDownloadSource,
        dir: File,
        part: File,
        sourceFile: File,
    ) {
        val url = model.urlFor(source) ?: throw AttemptFailure("该模型没有此下载源", progressed = false)
        // 旧分片来源未知或来自其他源时重新下载，避免混合不同服务器的内容。
        if (part.exists() && (!sourceFile.isFile || sourceFile.readText() != url)) {
            if (!part.delete()) throw FatalFailure("无法清除旧下载分片")
        }
        sourceFile.writeText(url)
        var downloaded = part.takeIf { it.isFile }?.length() ?: 0L
        // 分片比目标还大说明之前下坏了，重来。
        if (downloaded > model.sizeBytes) { part.delete(); downloaded = 0L }
        val startedAt = downloaded

        // 空间检查：还需要的字节数 + 64MB 余量。
        val needed = model.sizeBytes - downloaded
        if (dir.usableSpace in 1 until needed + 64L * 1024 * 1024) {
            throw FatalFailure("存储空间不足，还需约 ${(needed + 64L * 1024 * 1024) / (1024 * 1024)} MB")
        }

        _states.update { it + (model.id to DownloadState.Running(downloaded, model.sizeBytes, source)) }
        if (downloaded >= model.sizeBytes) return

        val request = Request.Builder().url(url)
            .apply { if (downloaded > 0) header("Range", "bytes=$downloaded-") }
            .build()
        try {
            coroutineScope {
                val call = http.newCall(request)
                // 取消时关闭阻塞中的网络调用；新任务等待当前写入器完全退出。
                val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { call.cancel() }
                }
                try {
                    call.execute().use { response ->
                        if (response.code == 416) {
                            part.delete()
                            sourceFile.delete()
                            throw AttemptFailure("断点范围已失效（HTTP 416），已重置分片", progressed = false)
                        }
                        if (response.code != 200 && response.code != 206) error("HTTP ${response.code}")
                        val body = response.body ?: error("服务器返回空响应")
                        // 服务端不支持 Range 时返回 200 全量，必须从头写。
                        val append = downloaded > 0 && response.code == 206
                        if (response.code == 206) {
                            if (!GGUFIntegrityValidator.validateContentRange(
                                    header = response.header("Content-Range"),
                                    expectedStart = downloaded,
                                    expectedTotal = model.sizeBytes,
                                )
                            ) {
                                part.delete()
                                sourceFile.delete()
                                throw AttemptFailure("服务器返回的续传范围不匹配，已重置分片", progressed = false)
                            }
                        } else {
                            // 全量响应：长度已知时先核对，避免把错误页面或其他版本当成模型。
                            val length = body.contentLength()
                            check(length < 0 || length == model.sizeBytes) { "文件大小与目录登记不符（$length）" }
                        }
                        if (!append) downloaded = 0L
                        RandomAccessFile(part, "rw").use { raf ->
                            if (append) raf.seek(downloaded) else raf.setLength(0L)
                            val input = body.byteStream()
                            val buffer = ByteArray(256 * 1024)
                            var lastPublished = downloaded
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                check(read.toLong() <= model.sizeBytes - downloaded) { "下载内容超过预期大小" }
                                raf.write(buffer, 0, read)
                                downloaded += read
                                if (downloaded - lastPublished >= 512 * 1024 || downloaded >= model.sizeBytes) {
                                    lastPublished = downloaded
                                    _states.update {
                                        it + (model.id to DownloadState.Running(downloaded, model.sizeBytes, source))
                                    }
                                }
                            }
                            runCatching { raf.fd.sync() }
                        }
                    }
                } finally { cancellation.cancel() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FatalFailure) {
            throw e
        } catch (e: AttemptFailure) {
            throw e
        } catch (e: Exception) {
            throw AttemptFailure(e.message ?: e.javaClass.simpleName, progressed = downloaded > startedAt)
        }
        currentCoroutineContext().ensureActive()
        val actual = part.length()
        if (actual != model.sizeBytes) {
            throw AttemptFailure("下载中断（${actual} / ${model.sizeBytes}），可点继续下载", progressed = actual > startedAt)
        }
    }

    /** Download all extra files of an SDXL-style image bundle. */
    private suspend fun downloadImageCompanions(
        context: Context,
        model: CatalogModel,
        preferred: ModelDownloadSource,
    ) {
        if (model.imageCompanions.isEmpty()) return
        val order = listOf(preferred, ModelDownloadSource.Mirror, ModelDownloadSource.HuggingFace).distinct()
        val total = model.totalDownloadBytes
        var completed = model.sizeBytes
        for (companion in model.imageCompanions) {
            val target = LocalImageModelCatalog.companionFile(context, model, companion)
            if (target.isFile && target.length() == companion.sizeBytes) {
                completed += companion.sizeBytes
                continue
            }
            val errors = mutableListOf<String>()
            var ok = false
            for (source in order) {
                val url = companion.urlFor(source) ?: continue
                try {
                    downloadCompanion(model, companion, source, url, target, completed, total)
                    ok = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    errors += "${source.shortLabel}：${e.message ?: e.javaClass.simpleName}"
                }
            }
            if (!ok) {
                throw FatalFailure(
                    "组件 ${companion.fileName} 下载失败：" + errors.joinToString("；")
                )
            }
            completed += companion.sizeBytes
        }
    }

    private suspend fun downloadCompanion(
        model: CatalogModel,
        companion: ImageCompanion,
        source: ModelDownloadSource,
        url: String,
        target: File,
        alreadyBytes: Long,
        totalBytes: Long,
    ) {
        val part = File(target.path + ".part")
        val sourceFile = File(part.path + ".source")
        part.parentFile?.mkdirs()
        if (part.exists() && (!sourceFile.isFile || runCatching { sourceFile.readText() }.getOrNull() != url)) {
            if (!part.delete()) throw FatalFailure("无法清除旧组件下载分片")
        }
        sourceFile.writeText(url)
        var downloaded = part.takeIf { it.isFile }?.length() ?: 0L
        if (downloaded > companion.sizeBytes) {
            part.delete()
            downloaded = 0L
        }
        val startedAt = downloaded
        try {
            if (downloaded < companion.sizeBytes) {
                coroutineScope {
                    val req = Request.Builder().url(url)
                        .apply { if (downloaded > 0L) header("Range", "bytes=$downloaded-") }
                        .build()
                    val call = http.newCall(req)
                    val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { call.cancel() }
                    }
                    try {
                        call.execute().use { response ->
                            if (response.code == 416) {
                                part.delete()
                                sourceFile.delete()
                                throw AttemptFailure("断点范围已失效（HTTP 416），已重置分片", progressed = false)
                            }
                            if (response.code != 200 && response.code != 206) error("HTTP ${response.code}")
                            val body = response.body ?: error("服务器返回空响应")
                            val append = downloaded > 0L && response.code == 206
                            if (response.code == 206) {
                                if (!GGUFIntegrityValidator.validateContentRange(
                                        header = response.header("Content-Range"),
                                        expectedStart = downloaded,
                                        expectedTotal = companion.sizeBytes,
                                    )
                                ) {
                                    part.delete()
                                    sourceFile.delete()
                                    throw AttemptFailure("服务器返回的组件续传范围不匹配", progressed = false)
                                }
                            } else {
                                val length = body.contentLength()
                                check(length < 0 || length == companion.sizeBytes) {
                                    "文件大小与目录登记不符（$length）"
                                }
                            }
                            if (!append) downloaded = 0L
                            RandomAccessFile(part, "rw").use { raf ->
                                if (append) raf.seek(downloaded) else raf.setLength(0L)
                                val input = body.byteStream()
                                val buffer = ByteArray(256 * 1024)
                                var lastPublished = downloaded
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    check(read.toLong() <= companion.sizeBytes - downloaded) { "下载内容超过预期大小" }
                                    raf.write(buffer, 0, read)
                                    downloaded += read
                                    if (downloaded - lastPublished >= 512 * 1024 || downloaded >= companion.sizeBytes) {
                                        lastPublished = downloaded
                                        _states.update {
                                            it + (model.id to DownloadState.Running(
                                                alreadyBytes + downloaded, totalBytes, source,
                                            ))
                                        }
                                    }
                                }
                                runCatching { raf.fd.sync() }
                            }
                        }
                    } finally {
                        cancellation.cancel()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AttemptFailure) {
            throw e
        } catch (e: Exception) {
            throw AttemptFailure(e.message ?: e.javaClass.simpleName, progressed = downloaded > startedAt)
        }
        currentCoroutineContext().ensureActive()
        if (part.length() != companion.sizeBytes) {
            throw AttemptFailure("下载中断（${part.length()} / ${companion.sizeBytes}）", progressed = part.length() > startedAt)
        }
        if (target.extension.equals("gguf", ignoreCase = true) && !GGUFIntegrityValidator.hasValidGGUFHeader(part)) {
            part.delete()
            sourceFile.delete()
            throw AttemptFailure("GGUF 文件头校验失败，已丢弃损坏分片", progressed = false)
        }
        val expected = companion.sha256
        if (!expected.isNullOrBlank()) {
            _states.update {
                it + (model.id to DownloadState.Running(
                    alreadyBytes + companion.sizeBytes, totalBytes, source, verifying = true
                ))
            }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            part.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (actualHash != expected) {
                part.delete()
                sourceFile.delete()
                throw AttemptFailure("SHA-256 校验失败，已丢弃该源的文件", progressed = false)
            }
        }
        if (target.exists() && target.isDirectory) {
            throw FatalFailure("目标位置存在同名目录「${target.name}」，拒绝覆盖")
        }
        try {
            SafeFileImporter.moveAtomically(part, target)
            sourceFile.delete()
        } catch (moveErr: Exception) {
            throw FatalFailure("无法原子替换组件文件（原文件已保留）：${moveErr.message ?: moveErr.javaClass.simpleName}")
        }
    }

    /** 完整性校验：字节数、GGUF 魔数与 SHA-256 都必须与官方一致；不符时删除分片，允许换源重下。 */
    private suspend fun verify(model: CatalogModel, source: ModelDownloadSource, part: File) {
        val actual = part.length()
        if (actual != model.sizeBytes) {
            throw AttemptFailure("文件大小校验失败（${actual} / ${model.sizeBytes}）", progressed = true)
        }
        if (model.storageFileName.endsWith(".gguf", ignoreCase = true) && !GGUFIntegrityValidator.hasValidGGUFHeader(part)) {
            part.delete()
            File(part.path + ".source").delete()
            throw AttemptFailure("GGUF 文件头损坏，已丢弃该源的文件", progressed = false)
        }
        val expected = model.expectedSha256 ?: return
        _states.update { it + (model.id to DownloadState.Running(actual, model.sizeBytes, source, verifying = true)) }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        part.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
        if (actualHash != expected) {
            part.delete()
            File(part.path + ".source").delete()
            throw AttemptFailure("SHA-256 校验失败，已丢弃该源的文件", progressed = false)
        }
    }
}
