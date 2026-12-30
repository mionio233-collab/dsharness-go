package io.github.hakunm.deepseekharness.shared

import io.github.hakunm.deepseekharness.shared.chat.ChatQueueState
import io.github.hakunm.deepseekharness.shared.chat.ExecutionTimelineSnapshot
import io.github.hakunm.deepseekharness.shared.chat.QueueDispatchMode
import io.github.hakunm.deepseekharness.shared.chat.QueuedPrompt
import io.github.hakunm.deepseekharness.shared.chat.TimelinePhase
import io.github.hakunm.deepseekharness.shared.design.DswGlassDefaults
import io.github.hakunm.deepseekharness.shared.design.GlassIntensity
import io.github.hakunm.deepseekharness.shared.design.GlassPluginOverride
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.shared.features.FeatureCatalog
import io.github.hakunm.deepseekharness.shared.features.FeatureRoute
import io.github.hakunm.deepseekharness.shared.platform.GlassRenderTier
import io.github.hakunm.deepseekharness.shared.platform.PlatformCapabilities
import io.github.hakunm.deepseekharness.shared.terminal.TerminalLine
import io.github.hakunm.deepseekharness.shared.terminal.TerminalLineKind
import io.github.hakunm.deepseekharness.shared.terminal.TerminalTab
import io.github.hakunm.deepseekharness.shared.workspace.DeepSeekChatImporter
import io.github.hakunm.deepseekharness.shared.workspace.WorkspaceOrganizationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedCoreTest {

    @Test
    fun glassTokensScaleAndAcceptPluginOverridesSafely() {
        val floating = DswGlassDefaults.specFor(GlassTier.FLOATING)
        val frosted = floating.scaled(GlassIntensity.FROSTED, hasBusyBackdrop = true)
        assertTrue(frosted.tintAlphaLight > floating.tintAlphaLight)
        assertTrue(frosted.blurDp > floating.blurDp)
        assertTrue(frosted.ior < floating.ior)

        val custom = GlassPluginOverride(
            variant = GlassVariant.TINTED,
            refraction = 0.8f,
            frost = 0.5f,
            tintAlpha = 0.72f,
        ).applyTo(floating)
        assertEquals(GlassVariant.TINTED, custom.variant)
        assertTrue(custom.ior in 1.5f..1.65f)
        assertEquals(0.72f, custom.tintAlphaLight, 0.001f)
    }

    @Test
    fun platformCapabilitiesSelectCorrectGlassRenderTier() {
        assertEquals(GlassRenderTier.LIGHTWEIGHT_FALLBACK, PlatformCapabilities.android(29).maxGlassRenderTier)
        assertEquals(GlassRenderTier.REALTIME_BLUR, PlatformCapabilities.android(31).maxGlassRenderTier)
        assertEquals(GlassRenderTier.OPTICAL_REFRACTION, PlatformCapabilities.android(33).maxGlassRenderTier)
        assertEquals(GlassRenderTier.OPTICAL_REFRACTION, PlatformCapabilities.ios(26).maxGlassRenderTier)
        assertTrue(PlatformCapabilities.ios(26).supportsLiveActivities)
        assertFalse(PlatformCapabilities.ios(26).supportsPhoneAutomation)
    }

    @Test
    fun featureCatalogRespectsSlimModeAndDesktopConnection() {
        val android = PlatformCapabilities.android(36)
        val fullConnected = FeatureCatalog.visible(slimMode = false, connectedDesktop = true, scopes = setOf("chat.read"), capabilities = android)
        assertTrue(fullConnected.any { it.route == FeatureRoute.COMPANION })
        assertTrue(fullConnected.any { it.route == FeatureRoute.DESKTOP_PLUGINS })

        val slimOffline = FeatureCatalog.visible(slimMode = true, connectedDesktop = false, scopes = emptySet(), capabilities = android)
        assertFalse(slimOffline.any { it.route == FeatureRoute.COMPANION })
        assertFalse(slimOffline.any { it.route == FeatureRoute.PLUGINS })
        assertFalse(slimOffline.any { it.route == FeatureRoute.DESKTOP_PLUGINS })
        assertTrue(slimOffline.any { it.route == FeatureRoute.TERMINAL })
    }

    @Test
    fun chatQueueEnqueuesReordersAndPopsFifo() {
        var queue = ChatQueueState()
        queue = queue.enqueue(QueuedPrompt("1", "s1", "  first  ", 10L))
        queue = queue.enqueue(QueuedPrompt("2", "s1", "second", 20L, mode = QueueDispatchMode.QUEUE))
        assertEquals(listOf("first", "second"), queue.forSession("s1").map { it.text })

        queue = queue.moveUp("s1", "2")
        assertEquals(listOf("second", "first"), queue.forSession("s1").map { it.text })

        val (next, remaining) = queue.popNext("s1")
        assertEquals("second", next?.text)
        assertEquals(1, remaining.forSession("s1").size)
        val (_, empty) = remaining.popNext("s1")
        assertNull(empty.popNext("s1").first)
    }

    @Test
    fun terminalTabBoundsLinesAndDeduplicatesHistory() {
        var tab = TerminalTab("t1", "Shell", "/workspace", remote = false)
        repeat(420) { i -> tab = tab.appendLine(TerminalLine("l$i", TerminalLineKind.STDOUT, "line $i")) }
        assertEquals(400, tab.lines.size)
        tab = tab.recordCommand("ls -la").recordCommand("pwd").recordCommand("ls -la")
        assertEquals(listOf("pwd", "ls -la"), tab.history)
    }

    @Test
    fun workspaceOrganizationPinsAndGroupsAndDeepSeekImporterParsesBothFormats() {
        var org = WorkspaceOrganizationState()
        org = org.togglePin("zeta").setGroup("alpha", "Work")
        assertEquals(listOf("zeta", "alpha", "beta"), org.ordered(listOf("beta", "alpha", "zeta")))

        val mappingJson = """
            [{
              "title": "Liquid Glass Plan",
              "mapping": {
                "root": { "id": "root", "parent": null, "children": ["n1"] },
                "n1": {
                  "id": "n1", "parent": "root", "children": ["n2"],
                  "message": { "fragments": [{ "type": "REQUEST", "content": "Design glass UI" }] }
                },
                "n2": {
                  "id": "n2", "parent": "n1", "children": [],
                  "message": { "fragments": [
                    { "type": "THINK", "content": "Consider SDF refraction" },
                    { "type": "RESPONSE", "content": "Use AGSL + SwiftUI glassEffect." }
                  ] }
                }
              }
            }]
        """.trimIndent()
        val parsed = DeepSeekChatImporter.parseJson(mappingJson)
        assertEquals(1, parsed.size)
        assertEquals("Liquid Glass Plan", parsed.single().title)
        assertEquals(2, parsed.single().messages.size)
        assertEquals("Consider SDF refraction", parsed.single().messages[1].reasoning)
        assertEquals("Use AGSL + SwiftUI glassEffect.", parsed.single().messages[1].content)

        val timeline = ExecutionTimelineSnapshot(phase = TimelinePhase.THINKING, headline = "思考中")
        assertTrue(timeline.visible)
    }
}
