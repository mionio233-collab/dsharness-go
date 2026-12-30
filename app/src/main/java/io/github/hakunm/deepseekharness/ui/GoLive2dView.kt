package io.github.hakunm.deepseekharness.ui

import android.annotation.SuppressLint
import android.webkit.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.hakunm.deepseekharness.plugins.GoLive2dFiles
import kotlinx.serialization.json.*

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun GoLive2dView(modelKey: String, working: Boolean, modifier: Modifier = Modifier, onTap: () -> Unit = {}) {
    val context = LocalContext.current
    var web by remember(modelKey) { mutableStateOf<WebView?>(null) }
    key(modelKey) {
        Box(modifier) {
            AndroidView(modifier = Modifier.matchParentSize(), factory = { ctx ->
                val files = GoLive2dFiles(ctx)
                WebView(ctx).apply {
                    web = this
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false; settings.allowContentAccess = false
                    settings.domStorageEnabled = false; settings.databaseEnabled = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    // All network access is constrained by CSP and the request
                    // interceptor. The interceptor also serves the local model.
                    settings.blockNetworkLoads = false
                    settings.setSupportMultipleWindows(false)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = true
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse {
                            val uri = request.url
                            val result = runCatching {
                                require(uri.scheme == "https" && uri.authority == "go-live2d.invalid" && request.method == "GET")
                                val path = uri.path.orEmpty()
                                val mime: String
                                val input: java.io.InputStream
                                when (path) {
                                    "/index.html", "/vendor.js", "/player.js" -> {
                                        mime = if (path.endsWith("html")) "text/html" else "application/javascript"
                                        input = ctx.assets.open("go-live2d${path}")
                                    }
                                    "/core.js" -> { mime = "application/javascript"; input = files.core.inputStream() }
                                    "/model-path.json" -> {
                                        val model = requireNotNull(files.model(modelKey))
                                        val root = java.io.File(files.root, modelKey)
                                        mime = "application/json"
                                        input = buildJsonObject { put("url", "/models/" + model.relativeTo(root).invariantSeparatorsPath) }.toString().byteInputStream()
                                    }
                                    else -> {
                                        require(path.startsWith("/models/"))
                                        val file = GoLive2dFiles.safeFile(java.io.File(files.root, modelKey), path.removePrefix("/models/"))
                                        mime = when (file.extension.lowercase()) { "json" -> "application/json"; "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"; else -> "application/octet-stream" }
                                        input = file.inputStream()
                                    }
                                }
                                WebResourceResponse(mime, "UTF-8", input)
                            }
                            return result.getOrElse { WebResourceResponse("text/plain", "UTF-8", 404, "Not found", emptyMap(), "资源缺失或已阻止".byteInputStream()) }
                        }
                        override fun onPageFinished(view: WebView, url: String) { view.evaluateJavascript("window.goPhase&&window.goPhase($working)", null) }
                    }
                    loadUrl("https://go-live2d.invalid/index.html")
                }
            }, onRelease = { it.stopLoading(); it.loadUrl("about:blank"); it.destroy(); web = null }, update = {
                it.evaluateJavascript("window.goPhase&&window.goPhase($working)", null)
            })
            Box(Modifier.matchParentSize().clickable(onClickLabel = "摸摸 Live2D 宠物") { web?.evaluateJavascript("window.goTap&&window.goTap()", null); onTap() })
        }
    }
}
