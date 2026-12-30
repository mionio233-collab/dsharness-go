package io.github.hakunm.deepseekharness.ui

import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.testTag
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.FileContent
import io.github.hakunm.deepseekharness.data.conversationImageReferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit


private val conversationMediaHttp = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

private fun publicMedia(reference: String): FileContent? = runCatching {
    val url = reference.toHttpUrlOrNull() ?: return@runCatching null
    require(url.scheme == "https" && url.username.isEmpty() && url.password.isEmpty())
    conversationMediaHttp.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (!response.isSuccessful) return@runCatching null
        val buffer = okio.Buffer()
        val source = response.body?.source() ?: return@runCatching null
        val limit = 20L * 1024 * 1024
        while (buffer.size <= limit && source.read(buffer, limit + 1 - buffer.size) != -1L) { }
        require(buffer.size <= limit)
        FileContent(buffer.readByteArray(), "", response.header("Content-Type"))
    }
}.getOrNull()

@Composable
internal fun RemoteConversationMedia(text: String, sessionId: String, viewModel: HarnessViewModel) {
    val references = remember(text) { conversationImageReferences(text) }
    references.forEach { reference -> RemoteConversationMediaReference(reference, sessionId, viewModel) }
    val inline = remember(text) { Regex("<svg\\b[\\s\\S]*?</svg>", RegexOption.IGNORE_CASE).findAll(text).map { it.value }.toList() }
    inline.forEach { MediaBytes(it.toByteArray(), true) }
}

@Composable
internal fun RemoteConversationMediaReference(reference: String, sessionId: String, viewModel: HarnessViewModel) {
    var finished by remember(sessionId, reference) { mutableStateOf(false) }
    val content by produceState<FileContent?>(null, sessionId, reference) {
        value = if (reference.startsWith("https://")) withContext(Dispatchers.IO) { publicMedia(reference) }
            else viewModel.chatAsset(sessionId, reference)
        finished = true
    }
    if (content == null) {
        Text(stringResource(if (finished) R.string.remote_image_failed else R.string.remote_image_loading))
    }
    content?.let {
        MediaBytes(it.bytes, it.contentType?.contains("svg") == true || reference.substringBefore('?').endsWith(".svg", true))
    }
}

@Composable
private fun MediaBytes(bytes: ByteArray, svg: Boolean) {
    if (svg) {
        val encoded = remember(bytes) { Base64.encodeToString(bytes, Base64.NO_WRAP) }
        AndroidView(
            factory = { context -> WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            } },
            modifier = Modifier.fillMaxWidth().height(260.dp).testTag("remote-svg-preview"),
            update = { web ->
                if (web.tag != encoded) {
                    web.tag = encoded
                    web.loadData("<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'\"></head><body style='margin:0'><img style='width:100%;height:250px;object-fit:contain' src='data:image/svg+xml;base64,$encoded'></body></html>", "text/html", "UTF-8")
                }
            },
            onRelease = { it.destroy() },
        )
    } else {
        val bitmap = remember(bytes) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inSampleSize = (maxOf(options.outWidth, options.outHeight) / 2048).coerceAtLeast(1)
            options.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
        val viewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
        bitmap?.let {
            Image(
                it.asImageBitmap(),
                stringResource(R.string.remote_image),
                Modifier.fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .clickable { viewer.openBitmap(it, "图片预览") },
                contentScale = ContentScale.Fit,
            )
        }
    }
}
