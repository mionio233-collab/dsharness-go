package io.github.hakunm.deepseekharness.data

import java.net.URI
import java.net.URLDecoder
import kotlinx.serialization.Serializable

/** Account sign-in QR is deliberately distinct from LAN connection pairing. */
data class AccountLoginQr(val serverUrl: String, val id: String, val scanToken: String) {
    companion object {
        fun matches(value: String): Boolean = value.startsWith("dsharness-go://account-login?")
        fun parse(value: String): AccountLoginQr {
            require(value.length <= 2048 && matches(value)) { "qr_invalid" }
            val uri = URI(value)
            require(uri.rawFragment == null && uri.rawUserInfo == null && uri.port == -1 && uri.path.isNullOrEmpty()) { "qr_invalid" }
            val pairs = uri.rawQuery.split('&').map {
                val parts = it.split('=', limit = 2)
                require(parts.size == 2) { "qr_invalid" }
                URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts[1], "UTF-8")
            }
            val data = pairs.toMap()
            require(pairs.size == data.size && data.keys == setOf("v", "id", "token", "server") && data["v"] == "1") { "qr_invalid" }
            val id = requireNotNull(data["id"])
            val token = requireNotNull(data["token"])
            require(id.matches(Regex("[A-Za-z0-9_-]{32,128}")) && token.matches(Regex("[A-Za-z0-9_-]{32,128}"))) { "qr_invalid" }
            return AccountLoginQr(AccountClient.normalizeServerUrl(requireNotNull(data["server"])), id, token)
        }
    }
}

@Serializable
data class AccountQrPreview(val computerName: String, val confirmationCode: String, val expiresAt: Long)

data class AccountQrApproval(val request: AccountLoginQr, val preview: AccountQrPreview, val userId: String, val deviceId: String)
