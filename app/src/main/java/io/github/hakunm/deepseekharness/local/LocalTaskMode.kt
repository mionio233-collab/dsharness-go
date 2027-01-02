package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalPermission
import kotlinx.serialization.Serializable

@Serializable
enum class LocalTaskMode { Smart, Phone, Workspace, ChatOnly }

/** A closed allowlist shared by schema selection and the execution boundary. */
object LocalTaskScope {
    val workspaceTools = setOf("read_file", "list_files", "search_files", "write_file", "delete_file")
    val phoneTools = setOf("phone_observe", "phone_action", "phone_capture")
    const val officeTool = "create_office_document"
    const val webSearchTool = "web_search"
    const val placesTool = "search_places"
    const val systemActionTool = "phone_system_action"
    val nativeTools = setOf(systemActionTool, "get_current_location", "get_weather", "get_device_status",
        "read_calendar_events", "search_contacts", "read_clipboard", "write_clipboard")
    const val imageTool = "generate_image"
    const val musicTool = "generate_music"
    const val videoTool = "generate_video"

    fun offered(mode: LocalTaskMode, permission: LocalPermission, toolProvider: Boolean,
                phoneReady: Boolean, imageReady: Boolean = false, coordinateReady: Boolean = false,
                musicReady: Boolean = false, videoReady: Boolean = false,
                officeReady: Boolean = false, placesReady: Boolean = false,
                settings: NativeCapabilitySettings = NativeCapabilitySettings()): Set<String> {
        if (!toolProvider) return emptySet()
        val native = nativeTools.filter { settings.allows(it) &&
            !(it == "get_current_location" && settings.locationPrivacy == LocationPrivacyLevel.PRECISE && permission == LocalPermission.ReadOnly) }
        val candidates = when (mode) {
            LocalTaskMode.Smart -> workspaceTools + "http_get" + webSearchTool + native + if (phoneReady) phoneTools else emptySet()
            LocalTaskMode.Phone -> native.toSet() + if (phoneReady) phoneTools else emptySet()
            LocalTaskMode.Workspace -> workspaceTools
            LocalTaskMode.ChatOnly -> emptySet()
        }
        val withCoordinates = if (coordinateReady && phoneReady && mode in setOf(LocalTaskMode.Smart, LocalTaskMode.Phone))
            candidates + "phone_gesture" else candidates
        val withMedia = if (mode == LocalTaskMode.Smart) withCoordinates +
            listOfNotNull(
                imageTool.takeIf { imageReady },
                musicTool.takeIf { musicReady },
                videoTool.takeIf { videoReady },
                placesTool.takeIf { placesReady && settings.locationAndWeather },
            )
            else withCoordinates
        val withOffice = if (officeReady && mode in setOf(LocalTaskMode.Smart, LocalTaskMode.Workspace))
            withMedia + officeTool else withMedia
        return withOffice.filterTo(linkedSetOf()) { permission.allows(it) && (it != "phone_gesture" || coordinateReady) }
    }

    /** Keep conversational content while removing the tool protocol from chat-only requests (unless Office generation is active). */
    fun requestHistory(mode: LocalTaskMode, messages: List<LocalMessage>, keepToolProtocol: Boolean = false): List<LocalMessage> =
        if (mode == LocalTaskMode.ChatOnly && !keepToolProtocol) messages.filter { it.role != "tool" }
            .map { it.copy(toolCallsJson = null, toolCallId = null) }
        else messages

    fun canExecute(name: String, originallyOffered: Set<String>, mode: LocalTaskMode,
                   permission: LocalPermission, toolProvider: Boolean, phoneReady: Boolean,
                   imageReady: Boolean = false, coordinateReady: Boolean = false,
                   musicReady: Boolean = false, videoReady: Boolean = false,
                   officeReady: Boolean = false, placesReady: Boolean = false,
                   settings: NativeCapabilitySettings = NativeCapabilitySettings()): Boolean =
        name in originallyOffered && name in offered(mode, permission, toolProvider, phoneReady, imageReady,
            coordinateReady, musicReady, videoReady, officeReady, placesReady, settings)

    /** Old releases used the explicit global phone opt-in for every local request. */
    fun restore(saved: LocalTaskMode?, legacyPhoneConsent: Boolean): LocalTaskMode =
        saved ?: if (legacyPhoneConsent) LocalTaskMode.Phone else LocalTaskMode.Smart

    fun switch(current: LocalTaskMode, requested: LocalTaskMode, busy: Boolean): LocalTaskMode =
        if (busy) current else requested
}
