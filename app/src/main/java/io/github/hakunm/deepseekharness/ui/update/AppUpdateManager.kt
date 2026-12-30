package io.github.hakunm.deepseekharness.ui.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import io.github.hakunm.deepseekharness.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * SemVer + Android build code comparator (modeled after dsh-go update/version.dart).
 * Accepts tags like "v1.0.12", "1.2.0-beta.1", "1.0.12+10012".
 */
@Immutable
data class AppSemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
    val build: Int? = null,
) : Comparable<AppSemVer> {

    val name: String
        get() = "$major.$minor.$patch" + if (preRelease.isNotEmpty()) "-${preRelease.joinToString(".")}" else ""

    override fun compareTo(other: AppSemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        val pre = comparePreRelease(preRelease, other.preRelease)
        if (pre != 0) return pre
        if (build != null && other.build != null) return build.compareTo(other.build)
        return 0
    }

    fun isNewerThan(other: AppSemVer): Boolean = compareTo(other) > 0

    companion object {
        private val PATTERN = Regex(
            """^[vV]?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+([0-9A-Za-z.-]+))?$""",
        )

        fun parse(raw: String?, buildOverride: Int? = null): AppSemVer? {
            val match = PATTERN.matchEntire(raw?.trim().orEmpty()) ?: return null
            val pre = match.groupValues[4].takeIf { it.isNotEmpty() }?.split('.')
            if (pre != null && pre.any { it.isEmpty() }) return null
            return AppSemVer(
                major = match.groupValues[1].toInt(),
                minor = match.groupValues[2].toInt(),
                patch = match.groupValues[3].toIntOrNull() ?: 0,
                preRelease = pre.orEmpty(),
                build = buildOverride ?: match.groupValues[5].toIntOrNull(),
            )
        }

        private fun comparePreRelease(a: List<String>, b: List<String>): Int {
            if (a.isEmpty() || b.isEmpty()) {
                return if (a.isEmpty() == b.isEmpty()) 0 else if (a.isEmpty()) 1 else -1
            }
            val n = minOf(a.size, b.size)
            for (i in 0 until n) {
                val ai = a[i].toIntOrNull()
                val bi = b[i].toIntOrNull()
                val cmp = when {
                    ai != null && bi != null -> ai.compareTo(bi)
                    ai != null -> -1
                    bi != null -> 1
                    else -> a[i].compareTo(b[i])
                }
                if (cmp != 0) return cmp
            }
            return a.size.compareTo(b.size)
        }
    }
}

@Immutable
data class AppReleaseInfo(
    val version: AppSemVer,
    val title: String,
    val notes: String,
    val publishedAt: String?,
    val apkUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long?,
    val sha256: String?,
    val releasePageUrl: String,
    val sourceLabel: String,
)

enum class UpdateCheckStatus {
    IDLE,
    CHECKING,
    AVAILABLE,
    UP_TO_DATE,
    FAILED,
}

enum class UpdateDownloadStatus {
    IDLE,
    DOWNLOADING,
    VERIFYING,
    READY,
    NEEDS_PERMISSION,
    INSTALLING,
    FAILED,
}

@Immutable
data class AppUpdateState(
    val currentVersion: AppSemVer,
    val autoCheckEnabled: Boolean = true,
    val sourceSpec: String = AppUpdateManager.DEFAULT_GITHUB_REPO,
    val checkStatus: UpdateCheckStatus = UpdateCheckStatus.IDLE,
    val checkMessage: String? = null,
    val lastCheckAtMillis: Long = 0L,
    val skippedVersion: String? = null,
    val latest: AppReleaseInfo? = null,
    val downloadStatus: UpdateDownloadStatus = UpdateDownloadStatus.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val activeMirrorLabel: String? = null,
    val downloadedApkPath: String? = null,
    val downloadError: String? = null,
    val sheetVisible: Boolean = false,
) {
    val hasUpdate: Boolean
        get() = latest != null && latest.version.isNewerThan(currentVersion)

    val isSkipped: Boolean
        get() = hasUpdate && skippedVersion == latest?.version?.name

    val progressFraction: Float?
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null

    val isDownloadingOrBusy: Boolean
        get() = downloadStatus in setOf(
            UpdateDownloadStatus.DOWNLOADING,
            UpdateDownloadStatus.VERIFYING,
            UpdateDownloadStatus.INSTALLING,
        )
}

/**
 * App-wide version checker, APK downloader (with automatic GitHub mirror fallback and
 * SHA-256 verification), and one-click Android PackageInstaller launcher.
 */
class AppUpdateManager private constructor(private val appContext: Context) {

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val json = Json { ignoreUnknownKeys = true }

    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private var downloadJob: Job? = null
    private var checkJob: Job? = null
    private var pendingAutoInstallAfterPermission = false

    private val currentSemVer: AppSemVer =
        AppSemVer.parse(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            ?: AppSemVer(1, 0, 0, build = BuildConfig.VERSION_CODE)

    private val _state = MutableStateFlow(
        AppUpdateState(
            currentVersion = currentSemVer,
            autoCheckEnabled = prefs.getBoolean(KEY_AUTO_CHECK, true),
            sourceSpec = prefs.getString(KEY_SOURCE_SPEC, DEFAULT_GITHUB_REPO)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_GITHUB_REPO,
            lastCheckAtMillis = prefs.getLong(KEY_LAST_CHECK_AT, 0L),
            skippedVersion = prefs.getString(KEY_SKIPPED_VERSION, null),
        ),
    )
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    fun setAutoCheckEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
        _state.update { it.copy(autoCheckEnabled = enabled) }
    }

    fun setSourceSpec(spec: String) {
        val cleaned = spec.trim().ifEmpty { DEFAULT_GITHUB_REPO }
        prefs.edit().putString(KEY_SOURCE_SPEC, cleaned).apply()
        _state.update {
            it.copy(
                sourceSpec = cleaned,
                checkStatus = UpdateCheckStatus.IDLE,
                checkMessage = null,
                latest = null,
            )
        }
    }

    fun openSheet() {
        _state.update { it.copy(sheetVisible = true) }
    }

    fun dismissSheet() {
        _state.update { it.copy(sheetVisible = false) }
    }

    fun skipLatestVersion() {
        val ver = _state.value.latest?.version?.name ?: return
        prefs.edit().putString(KEY_SKIPPED_VERSION, ver).apply()
        _state.update { it.copy(skippedVersion = ver, sheetVisible = false) }
    }

    /**
     * Silent startup / resume check honoring the 6-hour throttle and auto-check switch.
     * Opens the update sheet automatically if a newer, non-skipped release is published.
     */
    fun autoCheckOnLaunchIfDue() {
        // Local debug test builds should not auto-prompt to overwrite themselves with older/64-bit releases.
        if (BuildConfig.DEBUG) return
        val current = _state.value
        if (!current.autoCheckEnabled) return
        if (current.checkStatus == UpdateCheckStatus.CHECKING || current.isDownloadingOrBusy) return
        val elapsed = System.currentTimeMillis() - current.lastCheckAtMillis
        if (current.lastCheckAtMillis > 0L && elapsed < AUTO_CHECK_INTERVAL_MS) return
        checkForUpdates(userInitiated = false)
    }

    /**
     * Manual or automatic check against configured GitHub Releases repo or custom update.json feed.
     */
    fun checkForUpdates(userInitiated: Boolean) {
        if (_state.value.checkStatus == UpdateCheckStatus.CHECKING) return
        // If we already have a downloaded or active update when user taps manually, open the sheet right away
        if (userInitiated && _state.value.hasUpdate && _state.value.isDownloadingOrBusy) {
            _state.update { it.copy(sheetVisible = true) }
            return
        }
        checkJob?.cancel()
        checkJob = scope.launch {
            _state.update {
                it.copy(
                    checkStatus = UpdateCheckStatus.CHECKING,
                    checkMessage = if (userInitiated) "正在检查新版本…" else it.checkMessage,
                )
            }
            val source = _state.value.sourceSpec
            val result = withContext(Dispatchers.IO) { fetchLatestRelease(source) }
            val now = System.currentTimeMillis()
            result.onSuccess { release ->
                prefs.edit().putLong(KEY_LAST_CHECK_AT, now).apply()
                if (release == null) {
                    _state.update {
                        it.copy(
                            checkStatus = UpdateCheckStatus.UP_TO_DATE,
                            lastCheckAtMillis = now,
                            latest = null,
                            checkMessage = "暂无已发布的更新版本（当前 v${currentSemVer.name}）",
                        )
                    }
                    return@onSuccess
                }
                val newer = release.version.isNewerThan(currentSemVer)
                val cachedApk = cachedApkFile(release.version.name).takeIf { isValidApkFile(it) }
                val skipped = !userInitiated && _state.value.skippedVersion == release.version.name
                _state.update { prev ->
                    prev.copy(
                        checkStatus = if (newer) UpdateCheckStatus.AVAILABLE else UpdateCheckStatus.UP_TO_DATE,
                        lastCheckAtMillis = now,
                        latest = if (newer) release else null,
                        checkMessage = if (newer) "发现新版本 v${release.version.name}" else "当前已是最新版本 v${currentSemVer.name}",
                        downloadedApkPath = cachedApk?.absolutePath ?: prev.downloadedApkPath.takeIf { prev.latest?.version == release.version },
                        downloadStatus = if (cachedApk != null && newer) UpdateDownloadStatus.READY else {
                            if (prev.latest?.version == release.version) prev.downloadStatus else UpdateDownloadStatus.IDLE
                        },
                        downloadError = null,
                        sheetVisible = if (newer && !skipped) true else prev.sheetVisible,
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _state.update {
                    it.copy(
                        checkStatus = UpdateCheckStatus.FAILED,
                        checkMessage = if (userInitiated) {
                            "检查更新失败：${err.message ?: "网络不可用"}"
                        } else {
                            it.checkMessage
                        },
                    )
                }
            }
        }
    }

    /**
     * One-click update: reuses verified cached APK if present, otherwise downloads with
     * mirror fallback, verifies integrity, and triggers native Android package installation.
     */
    fun startOneClickUpdate() {
        val release = _state.value.latest ?: return
        val currentState = _state.value
        if (currentState.isDownloadingOrBusy) return

        // Already cached and valid -> re-verify SHA-256 and signing cert before install!
        val existing = currentState.downloadedApkPath?.let(::File)?.takeIf { isValidApkFile(it) }
            ?: cachedApkFile(release.version.name).takeIf { isValidApkFile(it) }
        if (existing != null) {
            downloadJob?.cancel()
            downloadJob = scope.launch {
                _state.update { it.copy(downloadStatus = UpdateDownloadStatus.VERIFYING, downloadError = null) }
                val ok = withContext(Dispatchers.IO) {
                    runCatching { verifyApkIntegrityAndSignature(existing, release.sha256) }.isSuccess
                }
                if (ok) {
                    triggerInstall(existing)
                } else {
                    runCatching { existing.delete() }
                    _state.update { it.copy(downloadStatus = UpdateDownloadStatus.IDLE, downloadedApkPath = null) }
                    startOneClickUpdate()
                }
            }
            return
        }

        val apkUrl = release.apkUrl
        if (apkUrl.isNullOrBlank() || !apkUrl.startsWith("https://", ignoreCase = true)) {
            _state.update {
                it.copy(
                    downloadStatus = UpdateDownloadStatus.FAILED,
                    downloadError = if (apkUrl.isNullOrBlank()) {
                        "该版本未附带可直接安装的 APK 文件，请点击下方「打开下载页」手动下载。"
                    } else {
                        "仅允许通过 HTTPS 安全下载安装包，已中止不安全下载。"
                    },
                )
            }
            return
        }

        downloadJob?.cancel()
        downloadJob = scope.launch {
            _state.update {
                it.copy(
                    downloadStatus = UpdateDownloadStatus.DOWNLOADING,
                    downloadedBytes = 0L,
                    totalBytes = release.apkSizeBytes ?: 0L,
                    downloadError = null,
                    activeMirrorLabel = null,
                )
            }

            val candidates = buildDownloadCandidates(apkUrl, release.sha256)
            var lastError: Throwable? = null
            var downloadedFile: File? = null

            for ((mirrorLabel, candidateUrl) in candidates) {
                _state.update { it.copy(activeMirrorLabel = mirrorLabel, downloadedBytes = 0L) }
                val attempt = withContext(Dispatchers.IO) {
                    runCatching {
                        downloadApkFromUrl(
                            url = candidateUrl,
                            versionName = release.version.name,
                            expectedSize = release.apkSizeBytes ?: 0L,
                        )
                    }
                }
                if (attempt.isSuccess) {
                    downloadedFile = attempt.getOrThrow()
                    break
                } else {
                    val err = attempt.exceptionOrNull()
                    if (err is CancellationException) throw err
                    lastError = err
                }
            }

            val apk = downloadedFile
            if (apk == null) {
                _state.update {
                    it.copy(
                        downloadStatus = UpdateDownloadStatus.FAILED,
                        downloadError = "下载失败：${lastError?.message ?: "网络异常，请稍后重试或通过浏览器下载"}",
                    )
                }
                return@launch
            }

            // Integrity verification (APK magic header + SHA-256 + release signing cert)
            _state.update { it.copy(downloadStatus = UpdateDownloadStatus.VERIFYING) }
            val verifyResult = withContext(Dispatchers.IO) {
                runCatching {
                    verifyApkIntegrityAndSignature(apk, release.sha256)
                    apk
                }
            }

            verifyResult.onSuccess { verifiedApk ->
                _state.update {
                    it.copy(
                        downloadStatus = UpdateDownloadStatus.READY,
                        downloadedApkPath = verifiedApk.absolutePath,
                        downloadError = null,
                    )
                }
                triggerInstall(verifiedApk)
            }.onFailure { err ->
                runCatching { apk.delete() }
                _state.update {
                    it.copy(
                        downloadStatus = UpdateDownloadStatus.FAILED,
                        downloadError = err.message ?: "安装包校验失败",
                    )
                }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _state.update {
            it.copy(
                downloadStatus = UpdateDownloadStatus.IDLE,
                downloadedBytes = 0L,
                downloadError = null,
            )
        }
    }

    /** Called on Activity ON_RESUME so returning from "允许安装未知应用" finishes installation seamlessly. */
    fun onAppResumed() {
        if (!pendingAutoInstallAfterPermission) return
        val apkPath = _state.value.downloadedApkPath ?: return
        val file = File(apkPath)
        if (!isValidApkFile(file)) {
            pendingAutoInstallAfterPermission = false
            return
        }
        if (canInstallPackages()) {
            pendingAutoInstallAfterPermission = false
            triggerInstall(file)
        }
    }

    fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        pendingAutoInstallAfterPermission = true
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        }.onFailure { err ->
            pendingAutoInstallAfterPermission = false
            _state.update {
                it.copy(
                    downloadStatus = UpdateDownloadStatus.FAILED,
                    downloadError = "无法打开系统安装权限页：${err.message}",
                )
            }
        }
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || appContext.packageManager.canRequestPackageInstalls()

    private fun triggerInstall(apkFile: File) {
        if (!canInstallPackages()) {
            pendingAutoInstallAfterPermission = true
            _state.update {
                it.copy(
                    downloadStatus = UpdateDownloadStatus.NEEDS_PERMISSION,
                    downloadedApkPath = apkFile.absolutePath,
                    downloadError = null,
                )
            }
            return
        }

        _state.update { it.copy(downloadStatus = UpdateDownloadStatus.INSTALLING, downloadError = null) }
        val result = runCatching {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }
        if (result.isSuccess) {
            _state.update { it.copy(downloadStatus = UpdateDownloadStatus.READY) }
        } else {
            _state.update {
                it.copy(
                    downloadStatus = UpdateDownloadStatus.FAILED,
                    downloadError = "无法拉起系统安装器：${result.exceptionOrNull()?.message}",
                )
            }
        }
    }

    private fun cachedApkFile(versionName: String): File {
        val safe = versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val dir = File(appContext.cacheDir, "app_updates").apply { mkdirs() }
        return File(dir, "dsharness-go-$safe.apk")
    }

    private fun isValidApkFile(file: File): Boolean {
        if (!file.isFile || file.length() < 64 * 1024L) return false
        return runCatching {
            val header = ByteArray(4)
            file.inputStream().use { it.read(header) }
            header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
        }.getOrDefault(false)
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun normalizeExpectedSha256(raw: String?): String? {
        val cleaned = raw?.removePrefix("sha256:")?.trim()?.lowercase(Locale.ROOT) ?: return null
        return cleaned.takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
    }

    private fun verifyApkIntegrityAndSignature(apk: File, expectedSha256: String?) {
        require(isValidApkFile(apk)) { "安装包不完整或已损坏" }
        val expectedHash = normalizeExpectedSha256(expectedSha256)
        if (expectedHash != null) {
            val actual = sha256Of(apk)
            require(actual.equals(expectedHash, ignoreCase = true)) {
                "SHA-256 校验未通过，已中止安装"
            }
        }
        if (!BuildConfig.DEBUG) {
            verifyApkMatchesInstalledSigner(apk)
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyApkMatchesInstalledSigner(apk: File) {
        val pm = appContext.packageManager
        val installedInfo = pm.getPackageInfo(appContext.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
        val archiveInfo = pm.getPackageArchiveInfo(apk.absolutePath, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            ?: error("无法解析安装包签名信息，已中止安装")
        val installedDigests = installedInfo.signingInfo?.apkContentsSigners.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
        val archiveDigests = archiveInfo.signingInfo?.apkContentsSigners.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
        require(installedDigests.isNotEmpty() && installedDigests.intersect(archiveDigests).isNotEmpty()) {
            "安装包签名证书与当前应用不一致，已中止安装"
        }
    }

    internal fun buildDownloadCandidates(rawUrl: String, sha256: String? = null): List<Pair<String, String>> {
        require(rawUrl.startsWith("https://", ignoreCase = true)) { "仅支持 HTTPS 下载地址" }
        val list = mutableListOf<Pair<String, String>>()
        val host = runCatching { Uri.parse(rawUrl).host.orEmpty() }.getOrDefault("")
        list += (host.ifBlank { "直连源" } to rawUrl)
        // Only enable third-party proxy mirrors when a valid 64-hex SHA-256 digest can verify the APK.
        val hasValidSha256 = normalizeExpectedSha256(sha256) != null
        if (hasValidSha256 && (host.equals("github.com", ignoreCase = true) ||
            host.endsWith(".githubusercontent.com", ignoreCase = true))
        ) {
            list += ("ghfast.top" to "https://ghfast.top/$rawUrl")
            list += ("gh-proxy.com" to "https://gh-proxy.com/$rawUrl")
        }
        return list
    }

    private fun downloadApkFromUrl(url: String, versionName: String, expectedSize: Long): File {
        require(url.startsWith("https://", ignoreCase = true)) { "安装包地址必须使用 HTTPS" }
        val target = cachedApkFile(versionName)
        val part = File(target.parentFile, "${target.name}.part")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "DSHarnessGo/${BuildConfig.VERSION_NAME}")
            .build()

        downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("响应体为空")
            val contentLength = body.contentLength().takeIf { it > 0L } ?: expectedSize
            var downloaded = 0L
            var lastEmit = 0L
            val buf = ByteArray(32 * 1024)

            part.outputStream().use { out ->
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L || (contentLength > 0L && downloaded >= contentLength)) {
                            lastEmit = now
                            _state.update {
                                it.copy(
                                    downloadedBytes = downloaded,
                                    totalBytes = maxOf(contentLength, downloaded),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (target.exists()) target.delete()
        check(part.renameTo(target)) { "保存安装包失败" }
        return target
    }

    private fun fetchLatestRelease(sourceSpec: String): Result<AppReleaseInfo?> = runCatching {
        val trimmed = sourceSpec.trim()
        require(!trimmed.startsWith("http://", ignoreCase = true)) { "更新源必须使用 HTTPS 安全连接" }
        if (trimmed.startsWith("https://", ignoreCase = true)) {
            val req = Request.Builder()
                .url(trimmed)
                .header("Accept", "application/json")
                .header("User-Agent", "DSHarnessGo/${BuildConfig.VERSION_NAME}")
                .build()
            apiClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@runCatching null
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val text = resp.body?.string().orEmpty()
                val obj = json.parseToJsonElement(text).jsonObject
                if ("tag_name" in obj) parseGitHubReleaseObject(obj, trimmed)
                else parseCustomManifestObject(obj, trimmed)
            }
        } else {
            val repo = trimmed
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removeSuffix(".git")
                .trim('/')
            require('/' in repo) { "仓库格式应为 owner/repo 或完整 https:// 更新源地址" }
            val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
            val req = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DSHarnessGo/${BuildConfig.VERSION_NAME}")
                .build()
            apiClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@runCatching null
                if (!resp.isSuccessful) error("GitHub API HTTP ${resp.code}")
                val text = resp.body?.string().orEmpty()
                val obj = json.parseToJsonElement(text).jsonObject
                parseGitHubReleaseObject(obj, "https://github.com/$repo/releases/latest")
            }
        }
    }

    private fun parseGitHubReleaseObject(obj: JsonObject, fallbackPage: String): AppReleaseInfo? {
        val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val version = AppSemVer.parse(tag) ?: return null
        val title = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().takeUnless { it.isNullOrBlank() } ?: "v${version.name}"
        val body = obj["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val published = obj["published_at"]?.jsonPrimitive?.contentOrNull?.take(10)
        val htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallbackPage

        val assets = (obj["assets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val apkAssets = assets.filter {
            it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true
        }
        val preferredApk = apkAssets.firstOrNull {
            val n = it["name"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase(Locale.ROOT)
            "arm64" in n || "universal" in n || "release" in n
        } ?: apkAssets.firstOrNull()

        val apkUrl = preferredApk?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
        val apkName = preferredApk?.get("name")?.jsonPrimitive?.contentOrNull
        val apkSize = preferredApk?.get("size")?.jsonPrimitive?.longOrNull
        val digest = preferredApk?.get("digest")?.jsonPrimitive?.contentOrNull

        return AppReleaseInfo(
            version = version,
            title = title,
            notes = body.ifBlank { "包含体验优化与稳定性修复。" },
            publishedAt = published,
            apkUrl = apkUrl,
            apkFileName = apkName,
            apkSizeBytes = apkSize,
            sha256 = digest,
            releasePageUrl = htmlUrl,
            sourceLabel = "GitHub Releases",
        )
    }

    private fun parseCustomManifestObject(obj: JsonObject, feedUrl: String): AppReleaseInfo? {
        val verRaw = obj["version"]?.jsonPrimitive?.contentOrNull
            ?: obj["tag_name"]?.jsonPrimitive?.contentOrNull
            ?: return null
        val buildCode = obj["versionCode"]?.jsonPrimitive?.intOrNull
            ?: obj["build"]?.jsonPrimitive?.intOrNull
        val version = AppSemVer.parse(verRaw, buildOverride = buildCode) ?: return null
        val notes = obj["notes"]?.jsonPrimitive?.contentOrNull
            ?: obj["changelog"]?.jsonPrimitive?.contentOrNull
            ?: obj["body"]?.jsonPrimitive?.contentOrNull
            ?: "包含新功能与问题修复。"
        val apkUrl = obj["apkUrl"]?.jsonPrimitive?.contentOrNull
            ?: obj["downloadUrl"]?.jsonPrimitive?.contentOrNull
            ?: obj["url"]?.jsonPrimitive?.contentOrNull
        val size = obj["sizeBytes"]?.jsonPrimitive?.longOrNull ?: obj["size"]?.jsonPrimitive?.longOrNull
        val sha256 = obj["sha256"]?.jsonPrimitive?.contentOrNull
        val published = obj["publishedAt"]?.jsonPrimitive?.contentOrNull?.take(10)
        val pageUrl = obj["releasePage"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: feedUrl

        return AppReleaseInfo(
            version = version,
            title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "v${version.name}",
            notes = notes,
            publishedAt = published,
            apkUrl = apkUrl,
            apkFileName = apkUrl?.substringBefore('?')?.substringAfterLast('/'),
            apkSizeBytes = size,
            sha256 = sha256,
            releasePageUrl = pageUrl,
            sourceLabel = runCatching { Uri.parse(feedUrl).host.orEmpty() }.getOrDefault("自定义更新源"),
        )
    }

    companion object {
        const val DEFAULT_GITHUB_REPO = "mionio233-collab/dsharness-go"
        const val DEFAULT_RELEASES_PAGE = "https://github.com/$DEFAULT_GITHUB_REPO/releases"
        private const val PREFS_NAME = "dsh_app_update_v1"
        private const val KEY_AUTO_CHECK = "auto_check_enabled"
        private const val KEY_LAST_CHECK_AT = "last_check_at_ms"
        private const val KEY_SKIPPED_VERSION = "skipped_version"
        private const val KEY_SOURCE_SPEC = "source_spec"
        private const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

        @Volatile
        private var instance: AppUpdateManager? = null

        fun get(context: Context): AppUpdateManager =
            instance ?: synchronized(this) {
                instance ?: AppUpdateManager(context.applicationContext).also { instance = it }
            }
    }
}
