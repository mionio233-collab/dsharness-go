package io.github.hakunm.deepseekharness.data

import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** All fields, including the origin and trust anchor, are saved in the encrypted store. */
@Serializable
class MobileCredential(
    val origin: String,
    val instanceId: String,
    val deviceId: String,
    val deviceToken: String,
    val deviceExpiresAt: Long,
    val ca: String? = null,
    val relay: AccountRelayTarget? = null,
)

class MobilePairing(val origin: String, val instanceId: String, val token: String, val ca: String?, val requiresCa: Boolean = true) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val officialKey = Regex("^dsh([12])\\.([a-f0-9]{64})\\.([A-Za-z0-9_-]{43})$")

        fun needsOrigin(source: String): Boolean = officialKey.matches(source.trim())

        fun parse(source: String, gatewayOrigin: String? = null): MobilePairing = try {
            require(source.length <= 65536)
            val raw = source.trim()
            val link = if (raw.startsWith("http://") || raw.startsWith("https://")) raw.toHttpUrl() else null
            val origin = link?.let {
                require(it.scheme == "https" && it.username.isEmpty() && it.password.isEmpty() && it.query == null)
                canonicalOrigin(it.newBuilder().encodedPath("/").fragment(null).build().toString())
            } ?: gatewayOrigin?.takeIf { officialKey.matches(raw) }?.let(::canonicalOrigin)
            val params = if (link != null) {
                require(link.encodedPath == "/mobile-access/pair")
                link.fragment.orEmpty().split('&')
                    .mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 } }
                    .associate { it[0] to java.net.URLDecoder.decode(it[1], Charsets.UTF_8.name()) }
            } else emptyMap()
            if (link != null && params["instance"] != null && params["token"] != null) {
                val instance = requireNotNull(params["instance"])
                val token = requireNotNull(params["token"])
                require(Regex("[a-f0-9]{64}").matches(instance))
                require(Regex("[A-Za-z0-9_-]{43}").matches(token))
                val pinned = when (params["trust"]) {
                    "system" -> false
                    "private-ca" -> true
                    null -> privateGatewayHost(requireNotNull(origin).toHttpUrl().host)
                    else -> error("Unknown gateway trust mode")
                }
                return MobilePairing(requireNotNull(origin), instance, token, null, requiresCa = pinned)
            }
            val payload = if (link != null) params["token"] ?: params["key"] ?: error("Missing pairing token") else raw
            officialKey.matchEntire(payload)?.let { match ->
                require(origin != null)
                return MobilePairing(origin, match.groupValues[2], match.groupValues[3], null,
                    match.groupValues[1] == "2" || privateGatewayHost(origin.toHttpUrl().host))
            }
            val legacyPayload = if (payload.startsWith("{")) payload else {
                Base64.getUrlDecoder().decode(payload.removePrefix("dsh-mobile:")).toString(Charsets.UTF_8)
            }
            val obj = json.parseToJsonElement(legacyPayload).jsonObject
            fun field(name: String) = obj[name]?.jsonPrimitive?.content ?: error("Missing field")
            val legacyOrigin = canonicalOrigin(field("origin"))
            if (origin != null) require(sameOrigin(legacyOrigin, origin.toHttpUrl()))
            val instance = field("instanceId")
            val token = field("token")
            require(Regex("[a-f0-9]{64}").matches(instance))
            require(Regex("[A-Za-z0-9_-]{43}").matches(token))
            val ca = obj["ca"]?.takeUnless { it == JsonNull }?.jsonPrimitive?.content?.takeUnless { it.isBlank() }
            ca?.let { validateCa(it, instance) }
            MobilePairing(legacyOrigin, instance, token, ca,
                requiresCa = ca != null || privateGatewayHost(legacyOrigin.toHttpUrl().host))
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid mobile pairing key. Copy the complete key or link from Mobile Access. / 移动访问配对信息无效，请重新复制完整密钥或链接。")
        }
    }
}

private fun privateGatewayHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".local") || host == "::1" ||
        host.startsWith("fc", ignoreCase = true) && ':' in host ||
        host.startsWith("fd", ignoreCase = true) && ':' in host ||
        host.startsWith("fe80:", ignoreCase = true)) return true
    val parts = host.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    return parts[0] == 10 || parts[0] == 127 ||
        parts[0] == 192 && parts[1] == 168 ||
        parts[0] == 172 && parts[1] in 16..31
}

internal fun canonicalOrigin(value: String): String {
    val url = value.toHttpUrl()
    require(url.scheme == "https" && url.username.isEmpty() && url.password.isEmpty())
    require(url.encodedPath == "/" && url.query == null && url.fragment == null)
    return url.toString().removeSuffix("/")
}

internal fun sameOrigin(origin: String, url: HttpUrl): Boolean {
    val expected = origin.toHttpUrl()
    return url.scheme == expected.scheme && url.host == expected.host && url.port == expected.port &&
        url.username.isEmpty() && url.password.isEmpty()
}

internal fun validateCa(encoded: String, instance: String): X509Certificate {
    val der = Base64.getDecoder().decode(encoded)
    require(der.size <= 16384)
    val ca = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    require(ca.encoded.contentEquals(der))
    ca.checkValidity()
    require(ca.basicConstraints >= 0 && ca.subjectX500Principal == ca.issuerX500Principal)
    ca.verify(ca.publicKey)
    val fingerprint = MessageDigest.getInstance("SHA-256").digest(ca.encoded)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    require(fingerprint == instance) { "Gateway certificate identity mismatch" }
    return ca
}

internal fun mobileHttp(origin: String, ca: String?, instance: String): OkHttpClient {
    canonicalOrigin(origin)
    val builder = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            require(sameOrigin(origin, chain.request().url)) { "Request left the paired gateway" }
            chain.proceed(chain.request())
        }
    if (ca != null) {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("paired-ca", validateCa(ca, instance))
        }
        val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        val trust = managers.trustManagers.filterIsInstance<X509TrustManager>().single()
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        builder.sslSocketFactory(context.socketFactory, trust)
    }
    return builder.build()
}

/** Fetches the LAN CA only through a temporary bootstrap client, then validates its fingerprint. */
private fun fetchGatewayCa(origin: String, instance: String): String {
    val trustAll = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
    }
    val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustAll), null) }
    val bootstrap = OkHttpClient.Builder()
        .sslSocketFactory(context.socketFactory, trustAll)
        .hostnameVerifier { _, _ -> true }
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .build()
    val request = Request.Builder().url("$origin/mobile-access/ca.cer").get().build()
    try {
        bootstrap.newCall(request).execute().use { response ->
            if (response.code == 404) throw IOException("Gateway CA is unavailable. / 网关 CA 证书不可用。")
            if (!response.isSuccessful) throw IOException("Gateway CA failed (HTTP ${response.code}) / 网关 CA 获取失败")
            val source = response.body?.source() ?: throw IOException("Empty gateway CA response")
            val buffer = okio.Buffer()
            while (buffer.size <= 16384) {
                if (source.read(buffer, 16385 - buffer.size) == -1L) break
            }
            require(buffer.size <= 16384) { "Gateway CA response too large" }
            val bytes = buffer.readByteArray()
            return Base64.getEncoder().encodeToString(bytes).also { encoded -> validateCa(encoded, instance) }
        }
    } finally {
        runCatching { bootstrap.dispatcher.executorService.shutdown() }
        runCatching { bootstrap.connectionPool.evictAll() }
    }
}

@Serializable
internal class MobileSession(
    val instanceId: String,
    val deviceId: String,
    val sessionToken: String,
    val csrfToken: String,
    val sessionExpiresAt: Long,
    val deviceToken: String? = null,
    val deviceExpiresAt: Long? = null,
) {
    fun validate(instance: String, device: String? = null, now: Long = System.currentTimeMillis()) {
        require(instanceId == instance && (device == null || deviceId == device)) { "Gateway identity changed. Pair again. / 网关身份已更改，请重新配对。" }
        require(deviceId.isNotBlank() && deviceId.length <= 128)
        require(Regex("[A-Za-z0-9_-]{43}").matches(sessionToken))
        require(Regex("[A-Za-z0-9_-]{43}").matches(csrfToken))
        require(sessionExpiresAt > now)
    }
}

/** Session renewal happens before a request; business writes are never replayed. */
class MobileGateway private constructor(
    val credential: MobileCredential,
    val http: OkHttpClient,
    private var session: MobileSession? = null,
    private var relayProxy: AccountRelayProxy? = null,
    private val proxyHolder: RelayProxyHolder? = null,
    private val accountCredentialProvider: (() -> AccountCredential)? = null,
) : java.io.Closeable {
    val endpoint = credential.origin + "/mobile-access/native/api/v1"

    /**
     * Ensures the loopback relay proxy is alive (rebuilding it after Android Doze or desktop
     * relay rotation). Must be called off the main thread when [forceRestart] is true.
     */
    @Synchronized
    fun ensureRelayHealthy(forceRestart: Boolean = false) {
        val target = credential.relay ?: return
        val provider = accountCredentialProvider ?: return
        val holder = proxyHolder ?: return
        val current = relayProxy
        if (!forceRestart && current != null && current.isAlive) return
        runCatching { current?.close() }
        val fresh = AccountRelayProxy(target, credential.origin, provider)
        relayProxy = fresh
        holder.current = fresh.proxy
        runCatching { http.connectionPool.evictAll() }
    }

    @Synchronized
    fun authenticate(builder: Request.Builder): Request.Builder {
        require(sameOrigin(credential.origin, builder.build().url)) { "Request left the paired gateway" }
        ensureRelayHealthy(forceRestart = false)
        val now = System.currentTimeMillis()
        var active = session
        if (active == null || active.sessionExpiresAt <= now + 30_000) {
            if (credential.deviceExpiresAt <= now) throw IOException("Device access expired. Pair again. / 设备授权已过期，请重新配对。")
            active = try {
                auth(http, credential.origin, "native-renew", mapOf("deviceToken" to credential.deviceToken))
            } catch (failure: IOException) {
                val msg = failure.message.orEmpty()
                val isHttpAuthRejection = msg.contains("HTTP 401") || msg.contains("HTTP 403") || msg.contains("HTTP 429")
                if (credential.relay != null && !isHttpAuthRejection) {
                    ensureRelayHealthy(forceRestart = true)
                    auth(http, credential.origin, "native-renew", mapOf("deviceToken" to credential.deviceToken))
                } else {
                    throw failure
                }
            }
            active.validate(credential.instanceId, credential.deviceId)
            session = active
        }
        builder.header("Accept", "application/json")
            .header("Origin", credential.origin)
            .header("Cookie", "dsh_ma_session=${active.sessionToken}")
        if (builder.build().method !in setOf("GET", "HEAD", "OPTIONS")) {
            builder.header("x-dsh-mobile-csrf", active.csrfToken)
        }
        return builder
    }

    @Synchronized
    fun invalidateSession() { session = null }

    override fun close() {
        // Do not evict the HTTP connection pool here: this close path can run on the UI thread
        // when a restore fails, and evicting a live TLS socket writes a close_notify packet,
        // which StrictMode rejects as NetworkOnMainThreadException. Idle sockets age out on
        // their own; shutting down the dispatcher releases idle threads safely without socket I/O.
        runCatching { http.dispatcher.executorService.shutdown() }
        relayProxy?.close()
    }

    private class RelayProxyHolder(@Volatile var current: java.net.Proxy) {
        val selector = object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI?): List<java.net.Proxy> = listOf(current)
            override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: IOException?) = Unit
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private fun relayOkHttp(origin: String, ca: String?, instanceId: String, holder: RelayProxyHolder): OkHttpClient =
            mobileHttp(origin, ca, instanceId).newBuilder()
                .proxySelector(holder.selector)
                // Cap parallel relay HTTP tunnels to 2 so connect bursts never starve the desktop relay.
                .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 2 })
                .readTimeout(120, TimeUnit.SECONDS)
                .build()

        fun restore(credential: MobileCredential, accountCredential: (() -> AccountCredential)? = null): MobileGateway {
            val proxy = credential.relay?.let { target ->
                AccountRelayProxy(target, credential.origin, requireNotNull(accountCredential) { "请登录原账号后连接电脑" })
            }
            val holder = proxy?.let { RelayProxyHolder(it.proxy) }
            val http = if (holder == null) {
                mobileHttp(credential.origin, credential.ca, credential.instanceId)
            } else {
                relayOkHttp(credential.origin, credential.ca, credential.instanceId, holder)
            }
            return MobileGateway(credential, http, relayProxy = proxy, proxyHolder = holder, accountCredentialProvider = accountCredential)
        }

        fun pairAccount(computer: AccountDevice, account: AccountCredential, accountCredential: () -> AccountCredential): MobileGateway {
            val remote = requireNotNull(computer.remote) { "电脑未开启远程连接" }
            val origin = canonicalOrigin(remote.origin)
            require(origin.toHttpUrl().host == "127.0.0.1") { "电脑连接信息无效" }
            validateCa(remote.ca, remote.instanceId)
            val target = AccountRelayTarget(account.serverUrl, computer.id, account.userId)
            val proxy = AccountRelayProxy(target, origin, accountCredential)
            val holder = RelayProxyHolder(proxy.proxy)
            try {
                val http = relayOkHttp(origin, remote.ca, remote.instanceId, holder)
                val session = auth(http, origin, "native-account-pair", emptyMap())
                session.validate(remote.instanceId)
                val token = requireNotNull(session.deviceToken)
                require(Regex("[A-Za-z0-9_-]{43}").matches(token))
                return MobileGateway(
                    MobileCredential(origin, remote.instanceId, session.deviceId, token, requireNotNull(session.deviceExpiresAt), remote.ca, target),
                    http, session, proxy, holder, accountCredential,
                )
            } catch (failure: Exception) {
                proxy.close()
                throw failure
            }
        }

        fun pair(input: MobilePairing, label: String): MobileGateway {
            require(label.trim().length in 1..64 && label.none { it.code < 32 || it.code == 127 }) {
                "Device name must contain 1–64 characters without control characters. / 设备名称须为 1–64 个字符，不能包含控制字符。"
            }
            val origin = canonicalOrigin(input.origin)
            val pairedCa = input.ca ?: if (input.requiresCa) fetchGatewayCa(origin, input.instanceId) else null
            val http = mobileHttp(input.origin, pairedCa, input.instanceId)
            val discovery = Request.Builder().url(input.origin + "/mobile-access/discovery")
                .header("Origin", input.origin).get().build()
            http.newCall(discovery).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Gateway discovery failed (HTTP ${response.code}) / 网关发现失败")
                val metadata = try { json.parseToJsonElement(readBounded(response)).jsonObject }
                    catch (_: Exception) { throw IOException("Invalid gateway discovery response / 网关发现响应无效") }
                require(metadata["instanceId"]?.jsonPrimitive?.content == input.instanceId &&
                    metadata["origin"]?.jsonPrimitive?.content?.let(::canonicalOrigin) == input.origin) {
                    "Gateway identity changed. Pair again. / 网关身份已更改，请重新配对。"
                }
                // Check capability before consuming a one-time pairing window.
                if ("nativeApi" in metadata) {
                    val api = metadata["nativeApi"] as? JsonObject
                    require(api?.get("version")?.jsonPrimitive?.intOrNull == 1 &&
                        api["prefix"]?.jsonPrimitive?.content == "/mobile-access/native/api/v1") {
                        "Desktop native API is unavailable or incompatible. Update the dsh-mobile plugin. / 桌面原生接口未就绪或不兼容，请更新 dsh-mobile 插件。"
                    }
                }
            }
            val session = auth(http, input.origin, "native-pair", mapOf("token" to input.token, "label" to label.trim()))
            session.validate(input.instanceId)
            val token = requireNotNull(session.deviceToken)
            require(Regex("[A-Za-z0-9_-]{43}").matches(token))
            val expires = requireNotNull(session.deviceExpiresAt)
            require(expires >= session.sessionExpiresAt)
            return MobileGateway(MobileCredential(input.origin, input.instanceId, session.deviceId, token, expires, pairedCa), http, session)
        }

        private fun readBounded(response: okhttp3.Response): String {
            val source = response.body?.source() ?: throw IOException("Empty gateway response")
            val buffer = okio.Buffer()
            while (buffer.size <= 16384) {
                if (source.read(buffer, 16385 - buffer.size) == -1L) break
            }
            require(buffer.size <= 16384) { "Gateway response too large" }
            return buffer.readUtf8()
        }

        private fun auth(http: OkHttpClient, origin: String, route: String, values: Map<String, String>): MobileSession {
            val body = JsonObject(values.mapValues { JsonPrimitive(it.value) }).toString()
            val request = Request.Builder().url("$origin/mobile-access/auth/$route")
                .header("Origin", origin).header("Accept", "application/json")
                .post(body.toRequestBody("application/json".toMediaType())).build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val message = when {
                        response.code == 401 && route == "native-pair" ->
                            "Pairing link is invalid, expired, replaced or already used (HTTP 401). Generate a new QR in Desktop Mobile Access, then scan it or paste its matching link. / 配对链接无效、已过期、被重新生成或已使用（HTTP 401）。请在电脑“移动访问”生成新二维码，再扫码或粘贴同一份链接。"
                        response.code == 401 && route == "native-account-pair" ->
                            "The desktop rejected the same-account connection (HTTP 401). Check that the computer is online, signed in with the same account and has Mobile Access enabled, then retry. / 电脑拒绝了同账号连接（HTTP 401）：请确认电脑在线、登录的是同一账号并已开启移动访问，然后重试。"
                        response.code == 403 && route == "native-account-pair" ->
                            "The computer has not approved this phone yet (HTTP 403). In the desktop plugin's “同账号远程连接”, tap the pending 请求连接 → “安全码一致，允许连接”, then retry. / 电脑还没有允许这台手机访问（HTTP 403）：请在电脑插件页「同账号远程连接」里点待处理的「请求连接」→「安全码一致，允许连接」，然后重试。"
                        response.code == 401 ->
                            "Saved device access is no longer valid (HTTP 401); the app retried with same-account pairing. If that still fails, allow the request on the computer or re-pair via Desktop Mobile Access → 本地局域网. / 已保存的设备授权已失效（HTTP 401），App 已改用同账号重新授权；若仍失败，请在电脑端允许「请求连接」，或在桌面「移动访问 → 本地局域网」重新配对。"
                        response.code == 429 ->
                            "Too many pairing attempts (HTTP 429). Wait before trying again. / 配对尝试过多（HTTP 429），请稍后重试。"
                        response.code == 409 ->
                            "Desktop device limit reached (HTTP 409). Remove an unused device in Mobile Access. / 桌面配对设备数量已达上限（HTTP 409），请在“移动访问”移除不用的设备。"
                        else -> "Mobile authentication failed (HTTP ${response.code}). / 移动访问认证失败（HTTP ${response.code}）。"
                    }
                    throw IOException(message)
                }
                return try { json.decodeFromString(MobileSession.serializer(), readBounded(response)) }
                catch (_: Exception) { throw IOException("Invalid mobile authentication response") }
            }
        }
    }
}
