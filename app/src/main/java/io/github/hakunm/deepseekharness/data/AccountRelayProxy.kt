package io.github.hakunm.deepseekharness.data

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** Loopback CONNECT proxy. The relay sees TLS ciphertext, never HTTP or device credentials. */
internal class AccountRelayProxy(
    private val target: AccountRelayTarget,
    origin: String,
    private val credential: () -> AccountCredential,
) : Closeable {
    private val destination = origin.toHttpUrl().let { "${it.host}:${it.port}" }
    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", listener.localPort))
    private val closed = AtomicBoolean(false)
    private val listenerRunning = AtomicBoolean(true)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val websockets = ConcurrentHashMap.newKeySet<WebSocket>()
    private val permits = Semaphore(6)
    private val executor = Executors.newCachedThreadPool { runnable -> Thread(runnable, "dsh-account-tls").apply { isDaemon = true } }
    private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).connectTimeout(15, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()

    /** True while the local loopback listener is open and accepting CONNECT tunnels. */
    val isAlive: Boolean
        get() = !closed.get() && listenerRunning.get() && !listener.isClosed

    init {
        executor.execute {
            try {
                while (!closed.get()) {
                    val socket = try { listener.accept() } catch (_: IOException) { break }
                    sockets.add(socket)
                    try {
                        executor.execute {
                            var acquired = false
                            try {
                                acquired = permits.tryAcquire(30, TimeUnit.SECONDS)
                                if (acquired && !closed.get()) forward(socket)
                            } finally {
                                sockets.remove(socket)
                                runCatching { socket.close() }
                                if (acquired) permits.release()
                            }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        sockets.remove(socket)
                        runCatching { socket.close() }
                    }
                }
            } finally {
                listenerRunning.set(false)
            }
        }
    }

    private fun openRelayWebSocket(socket: Socket, alive: AtomicBoolean): WebSocket? {
        // Two-attempt open with 650ms backoff survives the desktop plugin's 8-minute
        // ComputerAccountRelay.reconcile() WebSocket rotation without dropping the phone tunnel.
        for (attempt in 0 until 2) {
            if (closed.get() || socket.isClosed) return null
            if (attempt > 0) {
                try { Thread.sleep(650) } catch (_: InterruptedException) { return null }
            }
            val account = credential()
            if (account.userId != target.accountUserId || account.serverUrl.trimEnd('/') != target.serverUrl.trimEnd('/')) {
                throw IOException("账号已更换，请重新连接电脑")
            }
            val url = (target.serverUrl.trimEnd('/') + "/api/v1/relay/phone").toHttpUrl().newBuilder()
                .addQueryParameter("pc", target.computerId).build()
            val ready = CountDownLatch(1)
            val accepted = AtomicBoolean(false)
            val attemptAlive = AtomicBoolean(true)
            val candidate = http.newWebSocket(
                Request.Builder().url(url).header("Authorization", "Bearer ${account.accessToken}").build(),
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val type = runCatching { Json.parseToJsonElement(text).jsonObject["type"]?.jsonPrimitive?.content }.getOrNull()
                        if (type == "ready") {
                            accepted.set(true)
                            ready.countDown()
                        } else if (type != "waiting") {
                            attemptAlive.set(false)
                            webSocket.cancel()
                            ready.countDown()
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        if (!accepted.get() || bytes.size > 256 * 1024) {
                            webSocket.cancel()
                            return
                        }
                        try {
                            socket.getOutputStream().write(bytes.toByteArray())
                        } catch (_: IOException) {
                            webSocket.cancel()
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        attemptAlive.set(false)
                        if (accepted.get()) alive.set(false)
                        ready.countDown()
                        if (accepted.get()) runCatching { socket.close() }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        attemptAlive.set(false)
                        if (accepted.get()) alive.set(false)
                        ready.countDown()
                        webSocket.close(code, null)
                        if (accepted.get()) runCatching { socket.close() }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        attemptAlive.set(false)
                        if (accepted.get()) alive.set(false)
                        ready.countDown()
                        if (accepted.get()) runCatching { socket.close() }
                    }
                },
            )
            websockets.add(candidate)
            val waitSeconds = if (attempt == 0) 25L else 95L
            val ok = ready.await(waitSeconds, TimeUnit.SECONDS) && accepted.get() && attemptAlive.get() && !closed.get()
            if (ok) {
                return candidate
            }
            websockets.remove(candidate)
            candidate.cancel()
        }
        return null
    }

    private fun forward(socket: Socket) {
        var ws: WebSocket? = null
        try {
            socket.soTimeout = 120_000
            val input = socket.getInputStream()
            val header = StringBuilder()
            while (header.length < 8192 && !header.endsWith("\r\n\r\n")) {
                val byte = input.read()
                if (byte < 0) throw IOException("Proxy closed")
                header.append(byte.toChar())
            }
            if (!header.endsWith("\r\n\r\n") || header.lineSequence().first() != "CONNECT $destination HTTP/1.1") {
                throw IOException("Unexpected relay destination")
            }
            val alive = AtomicBoolean(true)
            ws = openRelayWebSocket(socket, alive) ?: throw IOException("电脑未授权或已离线")
            socket.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
            // The WebSocket heartbeat owns liveness. An idle pooled TLS connection
            // or a long-running event feed must not be cut off after two minutes.
            socket.soTimeout = 0
            val buffer = ByteArray(16 * 1024)
            while (!closed.get() && alive.get()) {
                val count = input.read(buffer)
                if (count < 0) break
                val started = System.nanoTime()
                while (ws.queueSize() > 512 * 1024) {
                    if (!alive.get() || closed.get() || System.nanoTime() - started > TimeUnit.SECONDS.toNanos(20)) {
                        throw IOException("Relay backpressure")
                    }
                    Thread.sleep(10)
                }
                if (!ws.send(buffer.toByteString(0, count))) break
            }
        } catch (_: Exception) {
            /* The HTTP caller receives a closed connection and its normal retry/error handling. */
        } finally {
            ws?.let { websockets.remove(it); it.cancel() }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        listenerRunning.set(false)
        runCatching { listener.close() }
        websockets.forEach { it.cancel() }
        sockets.forEach { runCatching { it.close() } }
        // No connectionPool.evictAll(): close() can run on the UI thread, and evicting a live
        // TLS socket writes a close_notify packet that StrictMode rejects (NetworkOnMainThread).
        executor.shutdownNow()
        http.dispatcher.executorService.shutdown()
    }
}
