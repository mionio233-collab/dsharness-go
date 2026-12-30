package io.github.hakunm.deepseekharness.shared.features

import io.github.hakunm.deepseekharness.shared.platform.PlatformCapabilities
import kotlinx.serialization.Serializable

/**
 * Declarative feature registry inspired by ccch1mneyyy/dsh-Go's `feature_catalog.dart`.
 * Replaces scattered boolean flags with typed routes, scope checks, platform gates,
 * and Slim Mode (minimal developer mode) filtering.
 */
@Serializable
enum class FeatureRoute {
    CHAT,
    FILES,
    TERMINAL,
    PLUGINS,
    DESKTOP_PLUGINS,
    AUTOMATIONS,
    COMPANION,
    SETTINGS,
    APPEARANCE,
    ACCOUNT,
    CONNECT,
    LOCAL_CONFIG,
    WORKSPACES,
}

@Serializable
enum class FeatureGroup {
    CORE,
    WORKSPACE_TOOLS,
    EXTENSIONS,
    SYSTEM,
}

data class FeatureDescriptor(
    val id: String,
    val route: FeatureRoute,
    val group: FeatureGroup,
    val titleZh: String,
    val titleEn: String,
    val visibleInSlimMode: Boolean = true,
    val requiresConnectedDesktop: Boolean = false,
    val requiredScope: String? = null,
    val requiresPhoneAutomation: Boolean = false,
)

object FeatureCatalog {
    val all: List<FeatureDescriptor> = listOf(
        FeatureDescriptor("chat", FeatureRoute.CHAT, FeatureGroup.CORE, "对话", "Chat", visibleInSlimMode = true),
        FeatureDescriptor("files", FeatureRoute.FILES, FeatureGroup.WORKSPACE_TOOLS, "文件", "Files", visibleInSlimMode = true),
        FeatureDescriptor("terminal", FeatureRoute.TERMINAL, FeatureGroup.WORKSPACE_TOOLS, "终端", "Terminal", visibleInSlimMode = true),
        FeatureDescriptor("workspaces", FeatureRoute.WORKSPACES, FeatureGroup.WORKSPACE_TOOLS, "工作区", "Workspaces", visibleInSlimMode = true),
        FeatureDescriptor("automations", FeatureRoute.AUTOMATIONS, FeatureGroup.WORKSPACE_TOOLS, "自动化", "Automations", visibleInSlimMode = true),
        FeatureDescriptor("plugins", FeatureRoute.PLUGINS, FeatureGroup.EXTENSIONS, "插件广场", "Plugins", visibleInSlimMode = false),
        FeatureDescriptor("desktop_plugins", FeatureRoute.DESKTOP_PLUGINS, FeatureGroup.EXTENSIONS, "电脑端插件", "Desktop Plugins", visibleInSlimMode = true, requiresConnectedDesktop = true),
        FeatureDescriptor("companion", FeatureRoute.COMPANION, FeatureGroup.EXTENSIONS, "陪伴舱", "Companion", visibleInSlimMode = false),
        FeatureDescriptor("appearance", FeatureRoute.APPEARANCE, FeatureGroup.SYSTEM, "外观与玻璃主题", "Appearance & Glass", visibleInSlimMode = true),
        FeatureDescriptor("settings", FeatureRoute.SETTINGS, FeatureGroup.SYSTEM, "设置", "Settings", visibleInSlimMode = true),
        FeatureDescriptor("account", FeatureRoute.ACCOUNT, FeatureGroup.SYSTEM, "账号", "Account", visibleInSlimMode = true),
        FeatureDescriptor("connect", FeatureRoute.CONNECT, FeatureGroup.SYSTEM, "连接电脑", "Connect Desktop", visibleInSlimMode = true),
        FeatureDescriptor("local_config", FeatureRoute.LOCAL_CONFIG, FeatureGroup.SYSTEM, "本机 API", "Local API", visibleInSlimMode = true),
    )

    fun visible(
        slimMode: Boolean,
        connectedDesktop: Boolean,
        scopes: Set<String>,
        capabilities: PlatformCapabilities,
    ): List<FeatureDescriptor> = all.filter { entry ->
        if (slimMode && !entry.visibleInSlimMode) return@filter false
        if (entry.requiresConnectedDesktop && !connectedDesktop) return@filter false
        if (entry.requiredScope != null && entry.requiredScope !in scopes) return@filter false
        if (entry.requiresPhoneAutomation && !capabilities.supportsPhoneAutomation) return@filter false
        true
    }
}
