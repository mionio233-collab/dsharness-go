package io.github.hakunm.deepseekharness.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class AccountHttpException(val status: Int, val errorCode: String) : Exception(errorCode) {
    /** True on HTTP 401 or explicit 403 auth/token/session revocation. */
    val isExplicitAuthRejection: Boolean
        get() {
            if (status == 401) return true
            if (status == 403) {
                val c = errorCode.lowercase()
                return "token" in c || "session" in c || "auth" in c || "revoked" in c
            }
            return false
        }
}

class AccountClient(
    private val http: OkHttpClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun register(serverUrl: String, username: String, email: String, password: String, nickname: String? = null, stableId: String? = null, proof: String = ""): AccountSession =
        requestSession(serverUrl, "/api/v1/auth/register", buildJsonObject {
            put("username", username); put("email", email); put("password", password)
            put("proof", proof)
            put("kind", "android"); put("platform", "android"); put("deviceName", androidDeviceLabel())
            stableId?.let { put("stableId", it) }
            nickname?.let { put("nickname", it) }
        })

    suspend fun sendCode(email: String, purpose: String, credential: AccountCredential? = null, server: String = DEFAULT_SERVER): AccountChallenge {
        val path = if (credential == null) "/api/v1/auth/verification/send" else "/api/v1/me/verification/send"
        return json.decodeFromJsonElement(AccountChallenge.serializer(), request(credential?.serverUrl ?: server, path,
            buildJsonObject { put("email", email); put("purpose", purpose) }, credential?.accessToken))
    }

    suspend fun verifyCode(challenge: String, code: String, server: String = DEFAULT_SERVER): AccountProof =
        json.decodeFromJsonElement(AccountProof.serializer(), request(server, "/api/v1/auth/verification/verify",
            buildJsonObject { put("challengeId", challenge); put("code", code) }, null))

    suspend fun resetPassword(email: String, password: String, proof: String, server: String = DEFAULT_SERVER) {
        request(server, "/api/v1/auth/reset-password", buildJsonObject {
            put("email", email); put("password", password); put("proof", proof)
        }, null)
    }

    suspend fun verifyEmail(credential: AccountCredential, proof: String) {
        request(credential.serverUrl, "/api/v1/me/verify-email", buildJsonObject { put("proof", proof) }, credential.accessToken)
    }

    suspend fun changeEmail(credential: AccountCredential, email: String, password: String, proof: String) {
        request(credential.serverUrl, "/api/v1/me/email", buildJsonObject {
            put("email", email); put("password", password); put("proof", proof)
        }, credential.accessToken)
    }

    suspend fun changePassword(credential: AccountCredential, currentPassword: String, password: String) {
        request(credential.serverUrl, "/api/v1/me/password", buildJsonObject {
            put("currentPassword", currentPassword); put("password", password)
        }, credential.accessToken)
    }

    suspend fun deleteAccount(credential: AccountCredential, password: String) {
        request(credential.serverUrl, "/api/v1/me/delete", buildJsonObject { put("password", password) }, credential.accessToken)
    }

    suspend fun uploadAvatar(credential: AccountCredential, bytes: ByteArray): AccountUser {
        if (bytes.isEmpty()) throw AccountHttpException(400, "avatar_invalid")
        if (bytes.size > MAX_AVATAR_BYTES) throw AccountHttpException(413, "avatar_too_large")
        val response = request(credential.serverUrl, "/api/v1/me/avatar", buildJsonObject {
            put("data", java.util.Base64.getEncoder().encodeToString(bytes))
        }, credential.accessToken, "PUT")
        return json.decodeFromJsonElement(AccountResponse.serializer(AccountUser.serializer()), response).user
            ?: error("missing user")
    }

    suspend fun removeAvatar(credential: AccountCredential): AccountUser {
        val response = request(credential.serverUrl, "/api/v1/me/avatar", null, credential.accessToken, "DELETE")
        return json.decodeFromJsonElement(AccountResponse.serializer(AccountUser.serializer()), response).user
            ?: error("missing user")
    }

    suspend fun avatar(credential: AccountCredential): ByteArray = withContext(Dispatchers.IO) {
        val url = "${normalizeServerUrl(credential.serverUrl)}/api/v1/me/avatar".toHttpUrl().newBuilder().apply {
            credential.user?.avatarVersion?.takeIf(String::isNotBlank)?.let { addQueryParameter("v", it) }
        }.build()
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer ${credential.accessToken}")
            .header("Cache-Control", "no-cache").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw AccountHttpException(response.code, "avatar_unavailable")
            val body = requireNotNull(response.body)
            val source = body.source()
            source.request(MAX_AVATAR_BYTES.toLong() + 1)
            if (source.buffer.size > MAX_AVATAR_BYTES) throw AccountHttpException(413, "avatar_too_large")
            source.readByteArray()
        }
    }
    suspend fun login(serverUrl: String, account: String, password: String, deviceName: String, stableId: String? = null): AccountSession =
        requestSession(serverUrl, "/api/v1/auth/login", buildJsonObject {
            put("account", account); put("password", password); put("deviceName", deviceName); put("kind", "android")
            put("platform", "android"); stableId?.let { put("stableId", it) }
        })

    suspend fun refresh(credential: AccountCredential): AccountSession =
        requestSession(credential.serverUrl, "/api/v1/auth/refresh", buildJsonObject { put("refreshToken", credential.refreshToken) })

    suspend fun logout(credential: AccountCredential) {
        request(credential.serverUrl, "/api/v1/auth/logout", buildJsonObject { put("refreshToken", credential.refreshToken) }, null)
    }

    suspend fun profile(credential: AccountCredential): AccountUser =
        request(credential.serverUrl, "/api/v1/me", null, credential.accessToken).let {
            json.decodeFromJsonElement(AccountResponse.serializer(AccountUser.serializer()), it).user
                ?: error("missing user")
        }

    suspend fun updateProfile(credential: AccountCredential, email: String?, nickname: String?, bio: String?): AccountUser =
        request(credential.serverUrl, "/api/v1/me", buildJsonObject {
            email?.let { put("email", it) }; nickname?.let { put("nickname", it) }; bio?.let { put("bio", it) }
        }, credential.accessToken, "PATCH").let {
            json.decodeFromJsonElement(AccountResponse.serializer(AccountUser.serializer()), it).user
                ?: error("missing user")
        }

    suspend fun devices(credential: AccountCredential): List<AccountDevice> =
        request(credential.serverUrl, "/api/v1/devices", null, credential.accessToken)
            .let { json.decodeFromJsonElement(DeviceList.serializer(), it).devices }

    suspend fun removeDevice(credential: AccountCredential, deviceId: String) {
        val encoded = normalizeServerUrl(credential.serverUrl).toHttpUrl().newBuilder()
            .addPathSegment("api").addPathSegment("v1").addPathSegment("devices")
            .addPathSegment(deviceId).build().encodedPath
        val basePath = normalizeServerUrl(credential.serverUrl).toHttpUrl().encodedPath.trimEnd('/')
        val relative = if (basePath.isNotEmpty() && encoded.startsWith(basePath)) encoded.removePrefix(basePath) else encoded
        request(credential.serverUrl, relative, null, credential.accessToken, "DELETE")
    }

    suspend fun previewQrLogin(credential: AccountCredential, qr: AccountLoginQr): AccountQrPreview =
        json.decodeFromJsonElement(AccountQrPreview.serializer(), request(credential.serverUrl, "/api/v1/auth/qr/preview",
            buildJsonObject { put("id", qr.id); put("scanToken", qr.scanToken) }, credential.accessToken))

    suspend fun confirmQrLogin(credential: AccountCredential, qr: AccountLoginQr, approve: Boolean) {
        request(credential.serverUrl, "/api/v1/auth/qr/confirm", buildJsonObject {
            put("id", qr.id); put("scanToken", qr.scanToken); put("approve", approve)
        }, credential.accessToken)
    }

    private suspend fun requestSession(serverUrl: String, path: String, body: kotlinx.serialization.json.JsonObject): AccountSession =
        json.decodeFromJsonElement(AccountSession.serializer(), request(serverUrl, path, body, null))

    private suspend fun request(serverUrl: String, path: String, body: kotlinx.serialization.json.JsonObject?, accessToken: String?, method: String = if (body == null) "GET" else "POST"): kotlinx.serialization.json.JsonElement =
        withContext(Dispatchers.IO) {
            val base = normalizeServerUrl(serverUrl)
            val request = Request.Builder().url("$base$path").apply {
                accessToken?.let { header("Authorization", "Bearer $it") }
                method(method, body?.toString()?.toRequestBody(JSON))
            }.build()
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val code = runCatching { json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
                    throw AccountHttpException(response.code, code?.takeIf { it.matches(Regex("[a-z_]{1,80}")) } ?: "request_failed")
                }
                if (text.isBlank()) kotlinx.serialization.json.JsonNull else json.parseToJsonElement(text)
            }
        }

    @kotlinx.serialization.Serializable
    private data class DeviceList(val devices: List<AccountDevice>)

    companion object {
        private const val MAX_AVATAR_BYTES = 1_048_576
        const val DEFAULT_SERVER = "https://api.azusan.art/dsh-go-account"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun normalizeServerUrl(value: String): String {
            val url = value.trim().trimEnd('/').toHttpUrl()
            require(url.isHttps || (url.scheme == "http" && url.host in setOf("127.0.0.1", "localhost"))) { "account_server_https_required" }
            require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) { "account_server_invalid" }
            return url.toString().trimEnd('/')
        }
    }
}
