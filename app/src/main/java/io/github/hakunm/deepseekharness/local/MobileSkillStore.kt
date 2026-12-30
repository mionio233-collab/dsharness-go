package io.github.hakunm.deepseekharness.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Installs instruction documents, never executes repository scripts. */
class MobileSkillStore(context: Context) {
    private val plugins = io.github.hakunm.deepseekharness.plugins.GoPluginStore.get(context)
    private val root = File(context.filesDir, "mobile_skills").apply { mkdirs() }
    fun installed(): List<File> = root.listFiles().orEmpty().filter { it.extension == "md" }.sortedBy { it.name }
    fun remove(file: File) { require(file.canonicalFile.parentFile == root.canonicalFile); file.delete() }
    suspend fun instructions(): String {
        plugins.ready.first { it }
        return (installed().take(8).joinToString("\n\n") {
        "[Installed user skill: ${it.name}]\n${it.readText().take(12000)}"
    } + "\n\n" + plugins.instructions() + "\n\n" + GO_PLUGIN_AUTHORING_INSTRUCTION).take(75000)
    }
    private companion object {
        val sharedHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .callTimeout(30, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }
    }

    suspend fun install(source: String): String = withContext(Dispatchers.IO) {
        val raw = source.trim()
        val url = when {
            raw.startsWith("https://github.com/") -> {
                val parts = raw.removePrefix("https://github.com/").trimEnd('/').split('/')
                require(parts.size >= 2)
                if (parts.size >= 5 && parts[2] == "blob") "https://raw.githubusercontent.com/${parts[0]}/${parts[1]}/${parts.drop(3).joinToString("/")}"
                else "https://raw.githubusercontent.com/${parts[0]}/${parts[1]}/main/SKILL.md"
            }
            else -> raw
        }
        val safeUrl = NetworkSafety.validateSafeHttpUrl(url, requireHttps = true)
        val text = NetworkSafety.executeWithSafeRedirects(sharedHttp, Request.Builder().url(safeUrl).get().build(), requireHttps = true).use { response ->
            check(response.isSuccessful) { "下载 HTTP ${response.code}；请指定仓库中 SKILL.md 的完整地址" }
            val bytes = NetworkSafety.readBoundedBytes(response, maxBytes = 65536, failOnExceed = true)
            String(bytes, Charsets.UTF_8)
        }
        require(text.isNotBlank() && !text.trimStart().startsWith("<!DOCTYPE", true)) { "不是有效技能文档" }
        val id = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        val file = File(root, "$id.md")
        file.writeText(text)
        file.name
    }
}
