package io.github.hakunm.deepseekharness.plugins

import android.content.Context
import io.github.hakunm.deepseekharness.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable data class GoCatalog(val schemaVersion: Int = 1, val plugins: List<GoCatalogEntry>)
@Serializable data class GoCatalogEntry(
    val id: String, val name: String, val version: Int, val author: String,
    val description: String = "", val url: String, val sha256: String,
    val categories: List<String> = emptyList(),
)

data class GoCatalogSnapshot(val entries: List<GoCatalogEntry>, val savedAt: Long)

class GoMarketplace(private val context: Context, private val http: OkHttpClient = defaultClient()) {
    companion object {
        const val PUBLIC_CATALOG = "https://raw.githubusercontent.com/mionio233-collab/dsh-go-plugins/refs/heads/main/dsh-go-catalog.json"
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder().callTimeout(40, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
        fun validateUrl(value: String): String {
            val url = value.trim().toHttpUrl()
            require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null) { "商城地址必须是无账号信息的 HTTPS 地址" }
            return url.toString()
        }
    }
    private fun download(url: String, limit: Int): ByteArray {
        val target = validateUrl(url)
        return http.newCall(Request.Builder().url(target).header("User-Agent", "DSH-Go-Plugin-Marketplace").build()).execute().use { response ->
            check(response.isSuccessful) { "下载失败 HTTP ${response.code}，请使用文件直链（不接受重定向）" }
            val body = response.body ?: error("服务器返回空文件")
            require(body.contentLength() <= limit) { "文件超过大小限制" }
            body.byteStream().use { GoPluginFormat.read(it, limit) }
        }
    }
    /** Topic ownership is not endorsement. Repositories remain the authors' publication source. */
    suspend fun discover(page: Int = 1): List<GoRepository> = withContext(Dispatchers.IO) {
        require(page in 1..50)
        val url = "https://api.github.com/search/repositories".toHttpUrl().newBuilder()
            .addQueryParameter("q", "topic:dsh-go-plugin archived:false")
            .addQueryParameter("sort", "updated").addQueryParameter("per_page", "20")
            .addQueryParameter("page", page.toString()).build()
        val root = Json.parseToJsonElement(download(url.toString(), 1024 * 1024).toString(Charsets.UTF_8)).jsonObject
        root["items"]!!.jsonArray.map { item ->
            val repo = item.jsonObject
            val fullName = repo.getValue("full_name").jsonPrimitive.content
            require(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(fullName))
            val branch = repo.getValue("default_branch").jsonPrimitive.content
            val raw = "https://raw.githubusercontent.com".toHttpUrl().newBuilder()
            fullName.split('/').forEach { raw.addPathSegment(it) }
            raw.addPathSegment(branch).addPathSegment("dsh-go-catalog.json")
            GoRepository(fullName, repo["description"]?.jsonPrimitive?.contentOrNull.orEmpty().take(2000),
                "https://github.com/$fullName", raw.build().toString())
        }
    }
    suspend fun catalog(source: String): List<GoCatalogEntry> = withContext(Dispatchers.IO) {
        val bytes = if (source.isBlank()) context.assets.open("go-marketplace/catalog.json").use { GoPluginFormat.read(it, 512 * 1024) }
        else download(source, 512 * 1024)
        val entries = parseCatalog(bytes, source)
        if (source.isNotBlank()) runCatching {
            val destination = cacheFile(source)
            destination.parentFile!!.mkdirs()
            val pending = File.createTempFile("catalog-", ".pending", destination.parentFile)
            try {
                pending.writeBytes(bytes)
                Files.move(pending.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                destination.parentFile!!.listFiles()?.filter { it.extension == "json" }
                    ?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach { it.delete() }
            } finally { pending.delete() }
        }
        entries
    }
    private fun cacheFile(source: String): File = File(context.cacheDir,
        "go-catalogs/${GoPluginFormat.sha256(validateUrl(source).toByteArray())}.json")

    suspend fun cachedCatalog(source: String): GoCatalogSnapshot? = withContext(Dispatchers.IO) {
        if (source.isBlank()) return@withContext null
        val file = cacheFile(source)
        runCatching {
            val bytes = file.inputStream().use { GoPluginFormat.read(it, 512 * 1024) }
            GoCatalogSnapshot(parseCatalog(bytes, source), file.lastModified())
        }.getOrNull()
    }
    private fun parseCatalog(bytes: ByteArray, source: String): List<GoCatalogEntry> {
        val catalog = GoPluginFormat.json.decodeFromString<GoCatalog>(bytes.toString(Charsets.UTF_8))
        require(catalog.schemaVersion == 1 && catalog.plugins.size <= 500) { "商城目录版本或数量不受支持" }
        require(catalog.plugins.map { it.id }.distinct().size == catalog.plugins.size) { "商城包含重复 ID" }
        catalog.plugins.forEach {
            require(it.name.length in 1..80 && it.author.length in 1..100 && it.description.length <= 2000 && it.version > 0)
            require(Regex("[a-fA-F0-9]{64}").matches(it.sha256)) { "缺少有效的 SHA-256 校验值" }
            require(it.categories.size <= 5 && it.categories.all { c -> c in setOf("glass", "pet", "theme", "background", "skill", "thinking") }) { "插件分类无效" }
            if (source.isBlank()) require(Regex("[a-z0-9.-]+\\.json").matches(it.url)) else validateUrl(it.url)
        }
        return catalog.plugins
    }
    suspend fun fetch(entry: GoCatalogEntry, source: String): GoPlugin = withContext(Dispatchers.IO) {
        val bytes = if (source.isBlank()) {
            require(Regex("[a-z0-9.-]+\\.json").matches(entry.url))
            context.assets.open("go-marketplace/${entry.url}").use { GoPluginFormat.read(it) }
        } else download(entry.url, GoPluginFormat.MAX_BYTES)
        require(GoPluginFormat.sha256(bytes).equals(entry.sha256, true)) { "插件校验失败，文件与商城目录不一致" }
        val plugin = GoPluginFormat.decode(bytes.toString(Charsets.UTF_8), BuildConfig.VERSION_CODE)
        require(plugin.id == entry.id && plugin.version == entry.version && plugin.name == entry.name && plugin.author == entry.author) { "插件身份与商城目录不一致" }
        GoPluginStore.validate(plugin)
        plugin
    }
}

data class GoRepository(val name: String, val description: String, val url: String, val catalog: String)
