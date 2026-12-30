package io.github.hakunm.deepseekharness.local

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.system.Os
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

enum class SafeFileImportPolicy {
    /** Never overwrite an existing file; pick `name (2).ext`, `name (3).ext`, ... instead. */
    SAVE_AS_UNIQUE_COPY,

    /** Stage to a temp file on the destination volume, validate, fsync, and atomically replace. */
    ATOMIC_OVERWRITE,
}

data class SafeFileImportResult(
    val destination: File,
    val wasSameFile: Boolean,
    val bytesWritten: Long,
)

enum class SafeFileImportErrorKind {
    INVALID_FILE_NAME,
    SOURCE_NOT_FOUND,
    SOURCE_IS_DIRECTORY,
    CANNOT_REPLACE_DIRECTORY,
    VALIDATION_FAILED,
    IO_FAILURE,
}

class SafeFileImportException(
    val kind: SafeFileImportErrorKind,
    override val message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Atomic, non-destructive file importer mirroring iOS `SafeFileImporter.swift`:
 * - Detects same-physical-file imports (canonical path + inode/dev via `Os.stat`/`Os.fstat`/`Files.isSameFile`) and returns safely without self-truncating/deleting.
 * - Refuses to replace any existing directory under BOTH policies (before staging AND before commit).
 * - Rejects empty/`.`/`..`/slash/NUL filenames and verifies canonical parent containment.
 * - Streams in 1 MiB chunks to `.dsh-import-<uuid>.tmp` on the target volume, checks cancellation, `fd.sync()`, verifies byte count, runs optional validation, atomically moves into place, and always cleans up `.tmp` on failure.
 */
object SafeFileImporter {
    private const val STREAM_BUFFER_BYTES = 1024 * 1024

    fun sanitizeFileName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." ||
            trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000')
        ) {
            throw SafeFileImportException(
                SafeFileImportErrorKind.INVALID_FILE_NAME,
                "文件名无效：$raw",
            )
        }
        return trimmed
    }

    fun areSamePhysicalFile(a: File, b: File): Boolean {
        if (!a.exists() || !b.exists()) return false
        val sameCanonical = runCatching { a.canonicalFile == b.canonicalFile }.getOrDefault(false)
        if (sameCanonical) return true
        val sameNio = runCatching { Files.isSameFile(a.toPath(), b.toPath()) }.getOrDefault(false)
        if (sameNio) return true
        return runCatching {
            val stA = Os.stat(a.absolutePath)
            val stB = Os.stat(b.absolutePath)
            stA.st_dev == stB.st_dev && stA.st_ino == stB.st_ino
        }.getOrDefault(false)
    }

    fun isSamePhysicalFile(resolver: ContentResolver, uri: Uri, target: File): Boolean {
        if (!target.exists()) return false
        if (uri.scheme == "file") {
            val path = uri.path ?: return false
            return areSamePhysicalFile(File(path), target)
        }
        return runCatching {
            val targetStat = Os.stat(target.absolutePath)
            resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val uriStat = Os.fstat(pfd.fileDescriptor)
                uriStat.st_dev == targetStat.st_dev && uriStat.st_ino == targetStat.st_ino
            } ?: false
        }.getOrDefault(false)
    }

    fun uniqueSiblingFile(destDir: File, fileName: String): File {
        val first = File(destDir, fileName)
        if (!first.exists()) return first
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 2
        while (counter < 10_000) {
            val candidate = File(destDir, "$stem ($counter)$ext")
            if (!candidate.exists()) return candidate
            counter++
        }
        return File(destDir, "$stem-${UUID.randomUUID().toString().take(8)}$ext")
    }

    /** Atomically writes [bytes] to [target] via a sibling `.tmp` file + `fsync` + `Files.move`. */
    fun writeBytesAtomically(target: File, bytes: ByteArray) {
        if (target.exists() && target.isDirectory) {
            throw SafeFileImportException(
                SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY,
                "目标路径是目录，无法覆盖：${target.name}",
            )
        }
        val parent = target.parentFile ?: throw SafeFileImportException(
            SafeFileImportErrorKind.IO_FAILURE,
            "无法确定目标父目录：${target.path}",
        )
        parent.mkdirs()
        val tmp = File(parent, ".dsh-write-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (target.exists() && target.isDirectory) {
                throw SafeFileImportException(
                    SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY,
                    "目标路径是目录，无法覆盖：${target.name}",
                )
            }
            moveAtomically(tmp, target)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    suspend fun importFile(
        source: File,
        destDir: File,
        preferredFileName: String? = null,
        policy: SafeFileImportPolicy = SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY,
        validateSource: ((File) -> Unit)? = null,
        validateStaged: ((File) -> Unit)? = null,
    ): SafeFileImportResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        importFileInternal(
            source = source,
            destDir = destDir,
            preferredFileName = preferredFileName,
            policy = policy,
            validateSource = validateSource,
            validateStaged = validateStaged,
            checkActive = { ctx.ensureActive() },
        )
    }

    fun importFileSync(
        source: File,
        destDir: File,
        preferredFileName: String? = null,
        policy: SafeFileImportPolicy = SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY,
        validateSource: ((File) -> Unit)? = null,
        validateStaged: ((File) -> Unit)? = null,
    ): SafeFileImportResult = importFileInternal(
        source = source,
        destDir = destDir,
        preferredFileName = preferredFileName,
        policy = policy,
        validateSource = validateSource,
        validateStaged = validateStaged,
        checkActive = {},
    )

    suspend fun importUri(
        context: Context,
        uri: Uri,
        destDir: File,
        preferredFileName: String,
        policy: SafeFileImportPolicy = SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY,
        maxBytes: Long? = null,
        validateStaged: ((File) -> Unit)? = null,
    ): SafeFileImportResult = withContext(Dispatchers.IO) {
        val safeName = sanitizeFileName(preferredFileName)
        val canonicalDir = destDir.canonicalFile.apply { mkdirs() }
        val initialTarget = resolveContainedChild(canonicalDir, safeName)

        if (initialTarget.exists() && initialTarget.isDirectory) {
            throw SafeFileImportException(
                SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY,
                "目标位置已有同名目录「$safeName」，拒绝覆盖。",
            )
        }
        val resolver = context.applicationContext.contentResolver
        if (initialTarget.isFile && isSamePhysicalFile(resolver, uri, initialTarget)) {
            if (validateStaged != null) {
                try {
                    validateStaged(initialTarget)
                } catch (e: SafeFileImportException) {
                    throw e
                } catch (e: Throwable) {
                    throw SafeFileImportException(SafeFileImportErrorKind.VALIDATION_FAILED, e.message ?: "文件校验失败", e)
                }
            }
            return@withContext SafeFileImportResult(initialTarget, wasSameFile = true, bytesWritten = initialTarget.length())
        }

        val finalTarget = when (policy) {
            SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY -> uniqueSiblingFile(canonicalDir, safeName)
            SafeFileImportPolicy.ATOMIC_OVERWRITE -> initialTarget
        }
        if (finalTarget.exists() && finalTarget.isDirectory) {
            throw SafeFileImportException(
                SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY,
                "目标位置已有同名目录「${finalTarget.name}」，拒绝覆盖。",
            )
        }

        val staged = File(canonicalDir, ".dsh-import-${UUID.randomUUID()}.tmp")
        val ctx = currentCoroutineContext()
        try {
            val written = resolver.openInputStream(uri)?.use { input ->
                streamToStaged(input, staged, maxBytes) { ctx.ensureActive() }
            } ?: throw SafeFileImportException(SafeFileImportErrorKind.SOURCE_NOT_FOUND, "无法打开所选文件")

            if (validateStaged != null) {
                try {
                    validateStaged(staged)
                } catch (e: SafeFileImportException) {
                    throw e
                } catch (e: Throwable) {
                    throw SafeFileImportException(SafeFileImportErrorKind.VALIDATION_FAILED, e.message ?: "文件校验失败", e)
                }
            }
            currentCoroutineContext().ensureActive()
            if (finalTarget.exists() && finalTarget.isDirectory) {
                throw SafeFileImportException(
                    SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY,
                    "目标位置已有同名目录「${finalTarget.name}」，拒绝覆盖。",
                )
            }
            val commitTarget = if (policy == SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY && finalTarget.exists()) {
                uniqueSiblingFile(canonicalDir, safeName)
            } else {
                finalTarget
            }
            moveAtomically(staged, commitTarget)
            SafeFileImportResult(commitTarget, wasSameFile = false, bytesWritten = written)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SafeFileImportException) {
            throw e
        } catch (e: Throwable) {
            throw SafeFileImportException(SafeFileImportErrorKind.IO_FAILURE, e.message ?: "导入文件失败", e)
        } finally {
            if (staged.exists()) staged.delete()
        }
    }

    private fun importFileInternal(
        source: File,
        destDir: File,
        preferredFileName: String?,
        policy: SafeFileImportPolicy,
        validateSource: ((File) -> Unit)?,
        validateStaged: ((File) -> Unit)?,
        checkActive: () -> Unit,
    ): SafeFileImportResult {
        if (!source.exists()) {
            throw SafeFileImportException(SafeFileImportErrorKind.SOURCE_NOT_FOUND, "源文件不存在：${source.name}")
        }
        if (source.isDirectory) {
            throw SafeFileImportException(SafeFileImportErrorKind.SOURCE_IS_DIRECTORY, "不能将目录当作文件导入：${source.name}")
        }
        val safeName = sanitizeFileName(preferredFileName ?: source.name)
        val canonicalDir = destDir.canonicalFile.apply { mkdirs() }
        val initialTarget = resolveContainedChild(canonicalDir, safeName)

        if (initialTarget.exists() && initialTarget.isDirectory) {
            throw SafeFileImportException(
                SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY,
                "目标位置已有同名目录「$safeName」，拒绝覆盖。",
            )
        }
        if (initialTarget.isFile && areSamePhysicalFile(source, initialTarget)) {
            validateSource?.let { runValidation(it, initialTarget) }
            validateStaged?.let { runValidation(it, initialTarget) }
            return SafeFileImportResult(initialTarget, wasSameFile = true, bytesWritten = initialTarget.length())
        }
        validateSource?.let { runValidation(it, source) }

        val finalTarget = when (policy) {
            SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY -> uniqueSiblingFile(canonicalDir, safeName)
            SafeFileImportPolicy.ATOMIC_OVERWRITE -> initialTarget
        }
        if (finalTarget.exists() && finalTarget.isDirectory) {
            throw SafeFileImportException(
                SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY,
                "目标位置已有同名目录「${finalTarget.name}」，拒绝覆盖。",
            )
        }

        val expectedSize = source.length()
        val staged = File(canonicalDir, ".dsh-import-${UUID.randomUUID()}.tmp")
        try {
            val written = FileInputStream(source).use { input ->
                streamToStaged(input, staged, maxBytes = null, checkActive = checkActive)
            }
            if (expectedSize >= 0 && written != expectedSize) {
                throw SafeFileImportException(
                    SafeFileImportErrorKind.IO_FAILURE,
                    "文件复制不完整（已写入 $written / $expectedSize 字节）",
                )
            }
            validateStaged?.let { runValidation(it, staged) }
            checkActive()
            if (finalTarget.exists() && finalTarget.isDirectory) {
                throw SafeFileImportException(
                    SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY,
                    "目标位置已有同名目录「${finalTarget.name}」，拒绝覆盖。",
                )
            }
            val commitTarget = if (policy == SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY && finalTarget.exists()) {
                uniqueSiblingFile(canonicalDir, safeName)
            } else {
                finalTarget
            }
            moveAtomically(staged, commitTarget)
            return SafeFileImportResult(commitTarget, wasSameFile = false, bytesWritten = written)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SafeFileImportException) {
            throw e
        } catch (e: Throwable) {
            throw SafeFileImportException(SafeFileImportErrorKind.IO_FAILURE, e.message ?: "导入文件失败", e)
        } finally {
            if (staged.exists()) staged.delete()
        }
    }

    private fun runValidation(validator: (File) -> Unit, file: File) {
        try {
            validator(file)
        } catch (e: SafeFileImportException) {
            throw e
        } catch (e: Throwable) {
            throw SafeFileImportException(SafeFileImportErrorKind.VALIDATION_FAILED, e.message ?: "文件校验失败", e)
        }
    }

    private fun resolveContainedChild(canonicalDir: File, safeName: String): File {
        val child = File(canonicalDir, safeName).canonicalFile
        if (child.parentFile != canonicalDir) {
            throw SafeFileImportException(
                SafeFileImportErrorKind.INVALID_FILE_NAME,
                "目标路径越界：$safeName",
            )
        }
        return child
    }

    private fun streamToStaged(
        input: InputStream,
        staged: File,
        maxBytes: Long?,
        checkActive: () -> Unit,
    ): Long {
        var total = 0L
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        FileOutputStream(staged).use { out ->
            while (true) {
                checkActive()
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (maxBytes != null && total > maxBytes) {
                    throw SafeFileImportException(
                        SafeFileImportErrorKind.VALIDATION_FAILED,
                        "文件超过最大限制（${maxBytes / (1024 * 1024)} MB）",
                    )
                }
                out.write(buffer, 0, read)
            }
            out.flush()
            runCatching { out.fd.sync() }
        }
        return total
    }

    fun moveAtomically(staged: File, target: File) {
        try {
            Files.move(
                staged.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                staged.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}
