package io.github.hakunm.deepseekharness

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

// MARK: - Deep Link Route & Parser (`dsharnessgo://...`) — 1:1 port of iOS DeepLinkRouter.swift

sealed class DshDeepLinkRoute {
    data class Chat(val prompt: String?) : DshDeepLinkRoute()
    data object NewChat : DshDeepLinkRoute()
    data object Theme : DshDeepLinkRoute()
    data object Plugins : DshDeepLinkRoute()
    data object Files : DshDeepLinkRoute()
    data object Automation : DshDeepLinkRoute()
    data object Settings : DshDeepLinkRoute()
    data object DesktopConnect : DshDeepLinkRoute()
}

object DshDeepLinkRouter {
    const val SCHEME = "dsharnessgo"

    fun parse(uri: Uri?): DshDeepLinkRoute? = uri?.toString()?.let(::parse)

    /**
     * Parses registered `dsharnessgo://` deep links (App Store / system shortcuts, widgets, external links).
     * Returns `null` for non-`dsharnessgo` schemes or malformed URLs so unrelated URLs are ignored safely.
     */
    fun parse(rawUrl: String): DshDeepLinkRoute? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!parsed.scheme.equals(SCHEME, ignoreCase = true)) return null

        val host = parsed.host?.lowercase(Locale.ROOT).orEmpty()
        val pathParts = parsed.rawPath.orEmpty()
            .split('/')
            .map { decodePercent(it).trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }

        val cleanPrompt = extractQueryParam(parsed.rawQuery, "prompt")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        return when (host) {
            "new", "new-chat" -> DshDeepLinkRoute.NewChat
            "themes", "theme" -> DshDeepLinkRoute.Theme
            "plugins" -> DshDeepLinkRoute.Plugins
            "files", "workspace" -> DshDeepLinkRoute.Files
            "automation", "automations" -> DshDeepLinkRoute.Automation
            "settings" -> DshDeepLinkRoute.Settings
            "desktop", "connect" -> DshDeepLinkRoute.DesktopConnect
            "event" -> when (pathParts.firstOrNull().orEmpty()) {
                "liquid-glass", "themes", "theme" -> DshDeepLinkRoute.Theme
                "plugins" -> DshDeepLinkRoute.Plugins
                "workspace", "files" -> DshDeepLinkRoute.Files
                else -> DshDeepLinkRoute.Chat(prompt = cleanPrompt)
            }
            else -> DshDeepLinkRoute.Chat(prompt = cleanPrompt)
        }
    }

    private fun extractQueryParam(rawQuery: String?, targetName: String): String? {
        if (rawQuery.isNullOrEmpty()) return null
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = decodeQueryComponent(if (eq >= 0) pair.substring(0, eq) else pair)
            if (key.equals(targetName, ignoreCase = true)) {
                return if (eq >= 0) decodeQueryComponent(pair.substring(eq + 1)) else ""
            }
        }
        return null
    }

    private fun decodePercent(s: String): String =
        runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun decodeQueryComponent(s: String): String =
        runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
}

object DeepLinkNavigation {
    val pendingRoute = MutableStateFlow<DshDeepLinkRoute?>(null)

    fun consume(intent: Intent?): Boolean {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return false
        val data = intent.data ?: return false
        val route = DshDeepLinkRouter.parse(data) ?: return false
        pendingRoute.value = route
        intent.data = null
        return true
    }
}
