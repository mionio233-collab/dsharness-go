package io.github.hakunm.deepseekharness.ui

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.webkit.*
import android.widget.ImageView
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.hakunm.deepseekharness.plugins.GoThemeMedia
import io.github.hakunm.deepseekharness.plugins.GoThemeMediaStore
import java.io.File

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun GoThemeMediaView(media: GoThemeMedia, modifier: Modifier = Modifier, store: GoThemeMediaStore, opacity: Float = 1f) {
    if (media.kind == "web") {
        val root = requireNotNull(media.folder)
        AndroidView(factory = { ctx -> WebView(ctx).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            alpha = opacity
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.blockNetworkLoads = false
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = true
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse {
                    val uri = request.url
                    val result = runCatching {
                        require(uri.scheme == "https" && uri.authority == "go-theme.invalid" && request.method == "GET")
                        val path = when (uri.path.orEmpty()) {
                            "", "/" -> "index.html"
                            else -> Uri0.decode(uri.path!!.removePrefix("/"))
                        }
                        val file = GoThemeMediaStore.safe(root, path)
                        val mime = when (file.extension.lowercase()) {
                            "html", "htm" -> "text/html"
                            "css" -> "text/css"
                            "js", "mjs" -> "application/javascript"
                            "json" -> "application/json"
                            "png" -> "image/png"
                            "jpg", "jpeg" -> "image/jpeg"
                            "webp" -> "image/webp"
                            "gif" -> "image/gif"
                            "svg" -> "image/svg+xml"
                            "mp4" -> "video/mp4"
                            "webm" -> "video/webm"
                            "mp3" -> "audio/mpeg"
                            "ogg" -> "audio/ogg"
                            "wav" -> "audio/wav"
                            else -> "application/octet-stream"
                        }
                        WebResourceResponse(mime, "UTF-8", file.inputStream())
                    }
                    return result.getOrElse { WebResourceResponse("text/plain", "UTF-8", 404, "Blocked", emptyMap(), "".byteInputStream()) }
                }
            }
            loadUrl("https://go-theme.invalid/index.html")
        } }, onRelease = { it.stopLoading(); it.loadUrl("about:blank"); it.destroy() })
    } else {
        val file = store.file(media)
        if (media.kind == "video") VideoBackground(file, modifier, opacity) else AnimatedImageBackground(file, modifier, opacity)
    }
}

private object Uri0 {
    fun decode(value: String): String = android.net.Uri.decode(value)
}

@Composable
private fun AnimatedImageBackground(file: File, modifier: Modifier, opacity: Float) {
    AndroidView(modifier = modifier, factory = { ctx -> ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        alpha = opacity
        contentDescription = null
        setImageDrawable(loadAnimated(ctx, file))
    } }, update = { image ->
        if (image.tag != file.absolutePath) {
            image.tag = file.absolutePath
            image.setImageDrawable(loadAnimated(image.context, file))
        }
    }, onRelease = { image ->
        (image.drawable as? AnimatedImageDrawable)?.stop()
        image.setImageDrawable(null)
    })
}

private fun loadAnimated(context: android.content.Context, file: File): Drawable? = if (Build.VERSION.SDK_INT >= 28) {
    runCatching {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)).also {
            if (it is AnimatedImageDrawable) {
                it.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                it.start()
            }
        }
    }.getOrElse { BitmapFactory.decodeFile(file.absolutePath)?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) } }
} else BitmapFactory.decodeFile(file.absolutePath)?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) }

@Composable
private fun VideoBackground(file: File, modifier: Modifier, opacity: Float) {
    AndroidView(modifier = modifier, factory = { ctx ->
        val view = TextureView(ctx).apply { alpha = opacity }
        var player: MediaPlayer? = null
        fun fit(texture: TextureView, width: Int, height: Int) {
            if (width <= 0 || height <= 0 || texture.width <= 0 || texture.height <= 0) return
            val videoAspect = width.toFloat() / height
            val viewAspect = texture.width.toFloat() / texture.height
            val matrix = Matrix()
            if (viewAspect > videoAspect) matrix.setScale(viewAspect / videoAspect, 1f, texture.width / 2f, texture.height / 2f)
            else matrix.setScale(1f, videoAspect / viewAspect, texture.width / 2f, texture.height / 2f)
            texture.setTransform(matrix)
        }
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                val p = MediaPlayer()
                player = p
                view.tag = p
                p.setDataSource(file.absolutePath)
                p.isLooping = true
                p.setVolume(0f, 0f)
                p.setSurface(Surface(surface))
                p.setOnVideoSizeChangedListener { _, videoWidth, videoHeight -> fit(view, videoWidth, videoHeight) }
                p.setOnPreparedListener { it.start(); fit(view, it.videoWidth, it.videoHeight) }
                p.prepareAsync()
            }
            override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                player?.let { fit(view, it.videoWidth, it.videoHeight) }
            }
            override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                player?.release(); player = null; view.tag = null; return true
            }
            override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) = Unit
        }
        view
    }, onRelease = {
        (it.tag as? MediaPlayer)?.release()
        it.tag = null
        it.surfaceTextureListener = null
    })
}

@Composable
internal fun GoMotionOverlay(motion: String?, modifier: Modifier = Modifier) {
    if (motion == null) return
    val transition = rememberInfiniteTransition(label = "theme-motion")
    val duration = when (motion) { "rain" -> 3200; "bubbles" -> 5200; "drift" -> 8000; else -> 6000 }
    val time by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(duration, easing = LinearEasing)), label = "theme-motion-time")
    Canvas(modifier) {
        val dropletLength = 18.dp.toPx()
        val angle = 0.38f
        when (motion) {
            "rain" -> repeat(52) { i ->
                val x = ((i * 47) % 101) / 100f * size.width
                val y = ((i * 19 / 100f + time * 1.8f) % 1f) * size.height
                val end = Offset(x - dropletLength * angle, y + dropletLength)
                drawLine(Color(0x447EC8FF), Offset(x, y), end, strokeWidth = 5.dp.toPx())
                drawLine(Color(0xC6D8F4FF), Offset(x, y), end, strokeWidth = 1.6.dp.toPx())
            }
            "bubbles" -> repeat(30) { i ->
                val seed = ((i * 31) % 97) / 100f
                val radius = (5 + i % 7).dp.toPx()
                val x = (seed * size.width + kotlin.math.sin((time * 6.28f) + i) * 9.dp.toPx())
                    .coerceIn(radius, size.width - radius)
                val y = (1.08f - ((i * 13 / 100f + time * 1.25f) % 1f)) * size.height
                val center = Offset(x, y)
                drawCircle(Color(0x38B8EBFF), radius = radius, center = center)
                drawCircle(Color(0xB8D7F5FF), radius = radius, center = center, style = Stroke(1.6.dp.toPx()))
                drawCircle(Color(0x99FFFFFF), radius = radius * .24f,
                    center = Offset(x - radius * .35f, y - radius * .35f))
            }
            "scan" -> {
                val y = time * size.height
                drawLine(Color(0x887FD8FF), Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
                drawCircle(Color(0x283BDFFF), radius = size.width * .35f, center = Offset(size.width * .8f, y))
            }
            "drift" -> repeat(38) { i ->
                val radius = (2.5f + i % 6 * 1.35f).dp.toPx()
                val x = (((i * 29) % 100) / 100f + time * .42f) % 1f * size.width
                val y = (((i * 37) % 100) / 100f + kotlin.math.sin((time * 6.28f) + i * .7f) * .035f) * size.height
                drawCircle(Color(0x24D9F1FF), radius = radius * 2.6f, center = Offset(x, y))
                drawCircle(Color(0xCCFFFFFF), radius = radius, center = Offset(x, y))
            }
        }
    }
}
