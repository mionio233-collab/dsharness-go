package io.github.hakunm.deepseekharness.plugins

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import io.github.hakunm.deepseekharness.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable data class InstalledGoPlugin(
    val plugin: GoPlugin, val enabled: Boolean = false, val source: String = "local",
    val previous: GoPlugin? = null,
    val previousSource: String? = null,
)
@Serializable data class GoPluginState(
    val installed: List<InstalledGoPlugin> = emptyList(), val safeMode: Boolean = false,
    val catalogUrl: String = "",
) {
    fun active(): List<GoPlugin> = if (safeMode) emptyList() else installed.filter { it.enabled }.map { it.plugin }
}

/** One atomic transaction contains package data, activation, provenance and rollback. */
class GoPluginStore internal constructor(context: Context) {
    private val appContext = context.applicationContext
    private val disk = File(context.filesDir, "go-plugins/state.json").apply { parentFile!!.mkdirs() }
    private val mutable = MutableStateFlow(GoPluginState())
    val state = mutable.asStateFlow()
    val ready = MutableStateFlow(false)
    val loadError = MutableStateFlow<String?>(null)
    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (disk.exists()) {
                    val value = disk.inputStream().use { GoPluginFormat.read(it, MAX_STORE_BYTES) }.toString(Charsets.UTF_8)
                    val saved = GoPluginFormat.json.decodeFromString<GoPluginState>(value)
                    saved.installed.forEach { validate(it.plugin); it.previous?.let(::validate) }
                    // Retire only the old bundled demo, never a user's local/custom cat.
                    val retiredDemos = setOf("go.sample.cat", "go.sample.mist", "go.sample.forest")
                    val auroraV2 by lazy {
                        runCatching {
                            appContext.assets.open("go-marketplace/go.official.liquid.aurora.json")
                                .use { GoPluginFormat.read(it).toString(Charsets.UTF_8) }
                                .let { GoPluginFormat.decode(it, BuildConfig.VERSION_CODE) }
                                .also(::validate)
                        }.getOrNull()
                    }
                    val migratedInstalled = saved.installed
                        .filterNot { it.plugin.id in retiredDemos && it.source == "builtin" }
                        .map { entry ->
                            if (entry.plugin.id == "go.official.liquid.aurora" &&
                                entry.source == "builtin" &&
                                (entry.plugin.composerChips != null || entry.plugin.version < 2)
                            ) {
                                val upgraded = auroraV2
                                if (upgraded != null) entry.copy(plugin = upgraded) else entry
                            } else entry
                        }
                    val migrated = saved.copy(installed = migratedInstalled)
                    mutable.value = migrated
                    if (migrated != saved) {
                        update(loading = true) { migrated }
                    }
                }
            } catch (e: Exception) { loadError.value = "插件存储读取失败，已停用扩展；原文件保留：${e.message}" }
            finally { ready.value = true }
        }
    }
    @Synchronized private fun update(loading: Boolean = false, transform: (GoPluginState) -> GoPluginState) {
        check((loading || ready.value) && loadError.value == null) { "插件存储尚未就绪或读取失败" }
        val next = transform(mutable.value)
        val bytes = GoPluginFormat.json.encodeToString(next).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_STORE_BYTES) { "插件存储超过 32 MB，请卸载不再使用的插件" }
        val pending = File(disk.parentFile, "state.json.pending")
        try {
            FileOutputStream(pending).use { it.write(bytes); it.fd.sync() }
            Files.move(pending.toPath(), disk.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) { pending.delete(); throw e }
        mutable.value = next
    }
    fun install(plugin: GoPlugin, source: String = "local") {
        validate(plugin)
        update { old ->
            val existing = old.installed.find { it.plugin.id == plugin.id }
            require(existing != null || old.installed.size < 48) { "最多安装 48 个插件" }
            // Updates never silently activate new skills or new extension points.
            val entry = InstalledGoPlugin(plugin, false, source, existing?.plugin, existing?.source)
            old.copy(installed = old.installed.filterNot { it.plugin.id == plugin.id } + entry)
        }
        io.github.hakunm.deepseekharness.ui.PluginBitmapCache.invalidatePluginAssets(plugin.id)
    }
    fun setEnabled(id: String, enabled: Boolean) = update { old ->
        val selected = old.installed.first { it.plugin.id == id }.plugin
        old.copy(installed = old.installed.map { entry ->
            when {
                entry.plugin.id == id -> entry.copy(enabled = enabled)
                enabled && overlaps(selected, entry.plugin) -> entry.copy(enabled = false)
                else -> entry
            }
        })
    }
    /** Disables enabled theme plugins so built-in OKLCH / wallpaper color choices take effect immediately. */
    fun disableThemePlugins() {
        if (!ready.value || loadError.value != null) return
        if (mutable.value.installed.none { it.enabled && it.plugin.theme != null }) return
        runCatching {
            update { old ->
                old.copy(installed = old.installed.map { entry ->
                    if (entry.enabled && entry.plugin.theme != null) entry.copy(enabled = false) else entry
                })
            }
        }
    }
    fun uninstall(id: String) {
        update { it.copy(installed = it.installed.filterNot { p -> p.plugin.id == id }) }
        io.github.hakunm.deepseekharness.ui.PluginBitmapCache.invalidatePluginAssets(id)
    }
    fun rollback(id: String) {
        update { it.copy(installed = it.installed.map { entry ->
            if (entry.plugin.id == id && entry.previous != null) entry.copy(plugin = entry.previous, previous = entry.plugin,
                source = entry.previousSource ?: "local", previousSource = entry.source, enabled = false) else entry
        }) }
        io.github.hakunm.deepseekharness.ui.PluginBitmapCache.invalidatePluginAssets(id)
    }
    fun safeMode(enabled: Boolean) = update { it.copy(safeMode = enabled) }
    fun catalog(url: String) = update { it.copy(catalogUrl = url.trim()) }
    fun instructions(): String = state.value.active().mapNotNull { p -> p.instructions?.let { "[DSH Go plugin: ${p.id}]\n$it" } }.joinToString("\n\n").take(24000)
    companion object {
        private const val MAX_STORE_BYTES = 32 * 1024 * 1024
        @Volatile private var instance: GoPluginStore? = null
        fun get(context: Context): GoPluginStore = instance ?: synchronized(this) {
            instance ?: GoPluginStore(context.applicationContext).also { instance = it }
        }
        internal fun overlaps(a: GoPlugin, b: GoPlugin) =
            (a.theme != null && b.theme != null) ||
                (a.glassPreset != null && b.glassPreset != null) ||
                (a.background != null && b.background != null) ||
                (a.pet != null && b.pet != null) ||
                (a.thinking != null && b.thinking != null)
        fun validate(plugin: GoPlugin) {
            GoPluginFormat.decode(GoPluginFormat.encode(plugin), BuildConfig.VERSION_CODE)
            listOfNotNull(plugin.background?.imageBase64, plugin.background?.imageBase64Dark, plugin.pet?.imageBase64).forEach(::imageBytes)
            plugin.thinking?.let { thinking ->
                val bytes = imageBytes(thinking.imageBase64)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth % thinking.columns == 0 && bounds.outHeight % thinking.rows == 0 &&
                    bounds.outWidth / thinking.columns == bounds.outHeight / thinking.rows &&
                    bounds.outWidth / thinking.columns >= 32) { "思考动画需为等大正方形网格，每帧至少 32 像素" }
            }
            plugin.pet?.spriteSheet?.let { sheet ->
                val bytes = imageBytes(requireNotNull(plugin.pet.imageBase64))
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth % sheet.columns == 0 && bounds.outHeight % sheet.rows == 0) { "图片尺寸必须整除精灵网格" }
            }
        }
        fun imageBytes(encoded: String): ByteArray {
            require(encoded.length <= 3 * 1024 * 1024) { "图片编码超过 3 MB" }
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096 && bounds.outWidth.toLong() * bounds.outHeight <= 4_194_304) { "图片无效或超过 4096 边长 / 400 万像素" }
            require(bounds.outMimeType in setOf("image/png", "image/jpeg", "image/webp")) { "仅支持 PNG、JPEG、WebP 图片" }
            return bytes
        }
    }
}
