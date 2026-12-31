package io.github.hakunm.deepseekharness.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.MediaStore
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private val markdownImagePattern = Regex(
    """!\[([^\]]*)]\(\s*(https://[^\s)<>"]+|data:image/[a-zA-Z0-9.+-]+;base64,[A-Za-z0-9+/=_\-\r\n]+)\s*\)""",
    RegexOption.IGNORE_CASE,
)
private val bareImageUrlPattern = Regex(
    """https://[^\s<>"')]+?\.(?:png|jpe?g|webp|gif)(?:\?[^\s<>"')]*)?""",
    RegexOption.IGNORE_CASE,
)
private val remoteImageClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

private const val MAX_REMOTE_IMAGE_BYTES = 15 * 1024 * 1024
private const val MAX_PREVIEW_EDGE_PX = 1600
private const val MAX_DISK_CACHE_BYTES = 100L * 1024 * 1024

private val remoteImageMemCache = object : android.util.LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
}
private val remoteImageMemTrimRegistered = java.util.concurrent.atomic.AtomicBoolean(false)

private fun ensureRemoteImageMemoryTrim(context: Context) {
    val appContext = context.applicationContext ?: return
    if (!remoteImageMemTrimRegistered.compareAndSet(false, true)) return
    appContext.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
        @Deprecated("Deprecated in Java")
        override fun onLowMemory() { remoteImageMemCache.evictAll() }
        override fun onTrimMemory(level: Int) {
            when {
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> remoteImageMemCache.evictAll()
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> remoteImageMemCache.trimToSize(8 * 1024 * 1024)
            }
        }
    })
}

private fun decodeSampledBitmapFromBytes(bytes: ByteArray, maxEdge: Int = MAX_PREVIEW_EDGE_PX): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxEdge) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

private fun decodeSampledBitmapFromFile(file: File, maxEdge: Int = MAX_PREVIEW_EDGE_PX): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxEdge) sample *= 2
    return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
}

private fun evictDiskImageCacheIfNeeded(cacheDir: File) {
    val files = cacheDir.listFiles()?.filter { it.isFile } ?: return
    var total = files.sumOf { it.length() }
    if (total <= MAX_DISK_CACHE_BYTES) return
    for (old in files.sortedBy { it.lastModified() }) {
        if (total <= (MAX_DISK_CACHE_BYTES * 8L) / 10L) break
        val len = old.length()
        if (old.delete()) total -= len
    }
}

/**
 * Extracts every unique inline image source from an assistant reply:
 * - Markdown `![alt](https://...)` (including signed CDN URLs without file extensions)
 * - Markdown `![alt](data:image/...;base64,...)`
 * - Bare `https://...(.png|.jpg|.jpeg|.webp|.gif)` URLs
 */
internal fun imageUrlsInReply(content: String): List<String> {
    if (content.isBlank()) return emptyList()
    val results = linkedSetOf<String>()
    markdownImagePattern.findAll(content).forEach { match ->
        val raw = match.groupValues[2].replace("\n", "").replace("\r", "").trim()
        if (raw.startsWith("https://", ignoreCase = true) || raw.startsWith("data:image/", ignoreCase = true)) {
            results += raw.trimEnd('.', ',', ')', ']', '。', '，', '）', '】')
        }
    }
    bareImageUrlPattern.findAll(content).forEach { match ->
        val clean = match.value.trimEnd('.', ',', ')', ']', '。', '，', '）', '】')
        if (clean.startsWith("https://", ignoreCase = true)) {
            results += clean
        }
    }
    return results.toList()
}

/** Strips raw `data:image/...;base64,...` Markdown tags from displayed prose so giant base64 blobs never print as text. */
internal fun stripInlineDataUriImagesForDisplay(content: String): String =
    markdownImagePattern.replace(content) { match ->
        val target = match.groupValues[2]
        if (target.startsWith("data:image/", ignoreCase = true)) "" else match.value
    }.trim()

internal fun imageCacheKey(source: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val chunkSize = 65536
    var offset = 0
    while (offset < source.length) {
        val end = minOf(offset + chunkSize, source.length)
        digest.update(source.substring(offset, end).toByteArray(Charsets.UTF_8))
        offset = end
    }
    return digest.digest().joinToString("") { "%02x".format(it) }.take(32)
}

internal fun decodeDataUriImageBytes(dataUri: String): Pair<ByteArray, String>? {
    if (!dataUri.startsWith("data:image/", ignoreCase = true)) return null
    val commaIdx = dataUri.indexOf(',')
    if (commaIdx <= 0) return null
    val header = dataUri.substring(5, commaIdx)
    val mime = header.substringBefore(';').lowercase()
    val base64 = dataUri.substring(commaIdx + 1).replace("\n", "").replace("\r", "").trim()
    if (base64.isEmpty() || base64.length > 28 * 1024 * 1024) return null
    val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return null
    if (bytes.isEmpty() || bytes.size > 20 * 1024 * 1024) return null
    return bytes to mime
}

private suspend fun loadCachedOrRemoteImage(
    context: Context,
    source: String,
    allowRemoteFetch: Boolean = true,
): Bitmap? = withContext(Dispatchers.IO) {
    ensureRemoteImageMemoryTrim(context)
    runCatching {
        val key = imageCacheKey(source)
        remoteImageMemCache.get(key)?.let { return@runCatching it }
        val cacheDir = File(context.cacheDir, "generated_image_cache").apply { mkdirs() }
        val cacheFile = File(cacheDir, "$key.img")
        if (cacheFile.isFile && cacheFile.length() in 1L..MAX_REMOTE_IMAGE_BYTES.toLong()) {
            decodeSampledBitmapFromFile(cacheFile)?.let { bmp ->
                remoteImageMemCache.put(key, bmp)
                return@runCatching bmp
            }
        }
        val bytes: ByteArray = if (source.startsWith("data:image/", ignoreCase = true)) {
            decodeDataUriImageBytes(source)?.first ?: return@runCatching null
        } else {
            if (!allowRemoteFetch) return@runCatching null
            val safeUrl = io.github.hakunm.deepseekharness.local.NetworkSafety.validateSafeHttpUrl(source, requireHttps = true)
            io.github.hakunm.deepseekharness.local.NetworkSafety.executeWithSafeRedirects(
                remoteImageClient,
                Request.Builder().url(safeUrl).get().build(),
                requireHttps = true,
            ).use { response ->
                if (!response.isSuccessful) return@runCatching null
                val ct = response.header("Content-Type").orEmpty().lowercase()
                if (ct.contains("text/html") || ct.contains("application/json")) return@runCatching null
                val downloaded = io.github.hakunm.deepseekharness.local.NetworkSafety.readBoundedBytes(
                    response,
                    maxBytes = MAX_REMOTE_IMAGE_BYTES,
                    failOnExceed = true,
                )
                if (downloaded.isEmpty()) return@runCatching null
                downloaded
            }
        }
        val bitmap = decodeSampledBitmapFromBytes(bytes) ?: return@runCatching null
        remoteImageMemCache.put(key, bitmap)
        runCatching {
            io.github.hakunm.deepseekharness.local.SafeFileImporter.writeBytesAtomically(cacheFile, bytes)
            evictDiskImageCacheIfNeeded(cacheDir)
        }
        bitmap
    }.getOrNull()
}

@Composable
internal fun RemoteImagePreviews(
    content: String,
    workspaceDir: File? = null,
    allowRemoteFetch: Boolean = true,
    staticExport: Boolean = false,
) {
    val sources = remember(content) { imageUrlsInReply(content) }
    if (sources.isEmpty()) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        sources.forEachIndexed { idx, source ->
            key(source) {
                val memCached = remember(source) { remoteImageMemCache.get(imageCacheKey(source)) }
                val bitmap by produceState<Bitmap?>(initialValue = memCached, key1 = source, key2 = allowRemoteFetch) {
                    value = memCached ?: loadCachedOrRemoteImage(context, source, allowRemoteFetch = allowRemoteFetch)
                }
                val loaded = bitmap
                if (loaded != null) {
                var savedAlbum by remember(source) { mutableStateOf(false) }
            var savedWorkspace by remember(source) { mutableStateOf(false) }
            val fileTitle = if (source.startsWith("data:image/", ignoreCase = true)) {
                "generated-${idx + 1}.png"
            } else {
                source.substringBefore('?').substringAfterLast('/').ifBlank { "generated-${idx + 1}.png" }
            }
            val shape = RoundedCornerShape(if (staticExport) 14.dp else 18.dp)
            Box(
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .border(
                        0.75.dp,
                        if (DswTheme.colors.isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f),
                        shape,
                    ),
            ) {
                Image(
                    bitmap = loaded.asImageBitmap(),
                    contentDescription = "生成图片",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = if (staticExport) 340.dp else 420.dp)
                        .then(if (staticExport) Modifier else Modifier.clickable { viewer.openBitmap(loaded, fileTitle) }),
                    contentScale = ContentScale.FillWidth,
                )
                if (!staticExport) {
                    // Floating pill actions: 存相册 + 存工作区
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FloatingImageActionPill(
                            icon = if (savedAlbum) Icons.Outlined.Check else Icons.Outlined.Download,
                            label = if (savedAlbum) "已存相册" else "存相册",
                            accented = savedAlbum,
                            onClick = {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching { saveBitmapToGallery(context, loaded) }.isSuccess
                                    }
                                    if (ok) savedAlbum = true
                                }
                            },
                        )
                        if (workspaceDir != null) {
                            FloatingImageActionPill(
                                icon = if (savedWorkspace) Icons.Outlined.Check else Icons.Outlined.FolderOpen,
                                label = if (savedWorkspace) "已存工作区" else "存工作区",
                                accented = savedWorkspace,
                                onClick = {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching {
                                                saveBitmapToWorkspace(loaded, workspaceDir, fileTitle)
                                            }.isSuccess
                                        }
                                        if (ok) savedWorkspace = true
                                    }
                                },
                            )
                        }
                    }
                }
            }
                }
            }
        }
    }
}

@Composable
private fun FloatingImageActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accented: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (accented) Color(0xFF16A34A).copy(alpha = 0.88f) else Color(0xFF0F172A).copy(alpha = 0.72f)
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(0.6.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
        Text(label, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

internal fun saveBitmapToWorkspace(bitmap: Bitmap, workspaceDir: File, requestedName: String): File {
    workspaceDir.mkdirs()
    val cleanBase = requestedName.substringBeforeLast('.')
        .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        .take(64)
        .ifBlank { "generated-${System.currentTimeMillis()}" }
    var target = File(workspaceDir, "$cleanBase.png")
    if (target.exists()) {
        target = File(workspaceDir, "$cleanBase-${System.currentTimeMillis() % 10000}.png")
    }
    target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return target
}

private fun shareBitmap(context: Context, bitmap: Bitmap) {
    val folder = File(context.cacheDir, "shared_images").apply { mkdirs() }
    val file = File(folder, "shared-image.png")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "分享图片"))
}

internal fun saveBitmapToGallery(context: Context, bitmap: Bitmap) {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "dsh-${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DSHarnessGo")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("无法创建相册文件")
    try {
        val out = resolver.openOutputStream(uri) ?: error("无法打开相册输出流")
        val ok = out.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(ok) { "图片编码写入失败" }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    } catch (failure: Throwable) {
        resolver.delete(uri, null, null)
        throw failure
    }
}
