package io.github.hakunm.deepseekharness.plugins

import io.github.hakunm.deepseekharness.local.LocalProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.util.concurrent.TimeUnit

/** Host-owned read-only integration. Packages never receive credentials or choose an endpoint. */
object GoWhaleBalance {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build()

    internal fun eligible(provider: LocalProvider): Boolean {
        val url = provider.baseUrl.toHttpUrlOrNull() ?: return false
        return provider.id == "deepseek" && provider.apiKey.isNotBlank() && url.isHttps &&
            url.host == "api.deepseek.com" && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            url.encodedPath.trimEnd('/') in listOf("", "/v1") && url.query == null && url.fragment == null
    }

    suspend fun read(providers: List<LocalProvider>, observe: suspend (String, String, String) -> Unit = { _, _, _ -> }): String = withContext(Dispatchers.IO) {
        val provider = providers.firstOrNull(::eligible) ?: return@withContext "请配置官方 DeepSeek API Key"
        http.newCall(Request.Builder().url("https://api.deepseek.com/user/balance")
            .header("Authorization", "Bearer ${provider.apiKey}").build()).execute().use { response ->
            check(response.isSuccessful) { "余额暂不可用（HTTP ${response.code}）" }
            val body = response.body ?: error("余额响应为空")
            val raw = body.byteStream().use { GoPluginFormat.read(it, 32768) }.toString(Charsets.UTF_8)
            val label = parse(raw)
            val account = GoPluginFormat.sha256(provider.apiKey.toByteArray()).take(24)
            Json.parseToJsonElement(raw).jsonObject.getValue("balance_infos").jsonArray.forEach { value ->
                val info = value.jsonObject
                observe(account, info.getValue("currency").jsonPrimitive.content, info.getValue("total_balance").jsonPrimitive.content)
            }
            label
        }
    }

    internal fun parse(raw: String): String {
        val root = Json.parseToJsonElement(raw).jsonObject
        val entries = root.getValue("balance_infos").jsonArray
        require(entries.size in 1..4)
        return entries.joinToString(" · ") { entry ->
            val info = entry.jsonObject
            val currency = info.getValue("currency").jsonPrimitive.content
            require(currency in setOf("CNY", "USD"))
            val amount = info.getValue("total_balance").jsonPrimitive.content
            require(amount.length <= 30)
            val value = BigDecimal(amount)
            require(value.scale() in 0..12 && value.precision() <= 20)
            "$currency ${value.toPlainString()}"
        }
    }
}
