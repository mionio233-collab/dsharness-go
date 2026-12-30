package io.github.hakunm.deepseekharness.plugins

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class GoPluginTest {
    private val cat = GoPlugin("test.cat", "Cat", author = "Tester", pet = GoPet())
    @Test fun portablePackageRoundTripsAllExtensionTypes() {
        val plugin = cat.copy(theme = GoTheme("#226644", "#99EEDD"),
            background = GoBackground(imageBase64Dark = "ZGFyaw==", motion = "rain", allowLocalMedia = true),
            instructions = "Explain clearly")
        assertEquals(plugin, GoPluginFormat.decode(GoPluginFormat.encode(plugin)))
        assertEquals(4, plugin.capabilities().size)
    }
    @Test fun rejectsDesktopScriptsAndUnknownCapabilities() {
        val text = GoPluginFormat.encode(cat).replace("\"schemaVersion\": 1", "\"schemaVersion\": 1, \"script\": \"evil.js\"")
        assertThrows(Exception::class.java) { GoPluginFormat.decode(text) }
    }
    @Test fun rejectsTraversalAndUnsupportedVersions() {
        listOf(cat.copy(id = "../cat"), cat.copy(id = "C:/cat"), cat.copy(schemaVersion = 3), cat.copy(minAppVersion = 999999), cat.copy(version = 0)).forEach {
            assertThrows(IllegalArgumentException::class.java) { GoPluginFormat.decode(GoPluginFormat.encode(it)) }
        }
    }
    @Test fun schemaVersion2SupportsCustomLiquidGlassPresetAndComposerChips() {
        val glass = GoGlassPreset(
            variant = "clear",
            ior = 1.48f,
            refraction = 0.72f,
            frost = 0.42f,
            blurDp = 26f,
            bevelDp = 13f,
            dispersion = 0.02f,
            specular = 0.74f,
            rimLight = "#FFFFFF",
            rimDark = "#9ED3FF",
            rimOpacity = 0.68f,
            tintLight = "#F2F8FF",
            tintDark = "#122038",
            tintAlpha = 0.56f,
            saturation = 1.42f,
        )
        val chips = listOf(GoComposerChip("审查", "请审查变更", "code"))
        val plugin = GoPlugin(
            id = "test.liquid.glass",
            name = "Liquid Glass Test",
            author = "Tester",
            schemaVersion = 2,
            glassPreset = glass,
            composerChips = chips,
        )
        val decoded = GoPluginFormat.decode(GoPluginFormat.encode(plugin))
        assertEquals(plugin, decoded)
        assertTrue("液态玻璃材质" in decoded.capabilities())
        assertTrue("输入栏快捷胶囊" in decoded.capabilities())

        // v1 plugin must fail closed if attempting to declare v2 glassPreset
        assertThrows(IllegalArgumentException::class.java) {
            GoPluginFormat.decode(GoPluginFormat.encode(plugin.copy(schemaVersion = 1)))
        }
        // Invalid optical parameters or color hex fail closed
        listOf(
            glass.copy(ior = 3.5f),
            glass.copy(blurDp = 99f),
            glass.copy(rimLight = "blue"),
            glass.copy(variant = "opaque"),
        ).forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) {
                GoPluginFormat.decode(GoPluginFormat.encode(plugin.copy(glassPreset = bad)))
            }
        }
        assertTrue(GoPluginStore.overlaps(plugin, plugin.copy(id = "test.liquid.other")))
    }
    @Test fun rejectsUnsafeAnimationAndColorValues() {
        listOf(cat.copy(pet = GoPet(idle = emptyList())), cat.copy(pet = GoPet(frameMillis = 1)),
            cat.copy(pet = GoPet(sizeDp = 10000)), cat.copy(background = GoBackground(opacity = 1f)),
            cat.copy(background = GoBackground(motion = "desktop-only")),
            cat.copy(theme = GoTheme("red", "#000000")), cat.copy(instructions = " ")).forEach {
            assertThrows(IllegalArgumentException::class.java) { GoPluginFormat.decode(GoPluginFormat.encode(it)) }
        }
    }
    @Test fun boundedReadRejectsOversizeEvenWithoutContentLength() {
        assertArrayEquals(byteArrayOf(1, 2, 3), GoPluginFormat.read(ByteArrayInputStream(byteArrayOf(1, 2, 3)), 3))
        assertThrows(IllegalArgumentException::class.java) { GoPluginFormat.read(ByteArrayInputStream(ByteArray(4)), 3) }
    }
    @Test fun shaMatchesKnownFixture() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", GoPluginFormat.sha256("abc".toByteArray()))
    }
    @Test fun independentExtensionsDoNotConflict() {
        assertFalse(GoPluginStore.overlaps(cat, cat.copy(pet = null, background = GoBackground())))
        assertTrue(GoPluginStore.overlaps(cat, cat.copy(id = "test.other")))
    }
}
