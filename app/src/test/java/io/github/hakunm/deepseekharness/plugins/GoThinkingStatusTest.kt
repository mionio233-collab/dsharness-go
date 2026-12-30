package io.github.hakunm.deepseekharness.plugins

import org.junit.Assert.*
import org.junit.Test

class GoThinkingStatusTest {
    private val thinking = GoThinkingStatus("c3ByaXRl", 2, 2, listOf(100, 200, 100, 300),
        "蓝色大肥鱼干饭中，用时{duration}")
    private val plugin = GoPlugin("go.official.rice.thinking", "干饭", author = "DSHarness Go",
        minAppVersion = 10010, thinking = thinking)

    @Test fun portableThinkingPackagePreservesAnimationAndExactLabel() {
        assertEquals(plugin, GoPluginFormat.decode(GoPluginFormat.encode(plugin), 10010))
        assertEquals("蓝色大肥鱼干饭中，用时6 分 13 秒", thinking.label("6 分 13 秒"))
        assertEquals(listOf("思考状态"), plugin.capabilities())
        assertThrows(IllegalArgumentException::class.java) { GoPluginFormat.decode(GoPluginFormat.encode(plugin), 10009) }
    }

    @Test fun framesHonorTheirOwnDurationsAndWrapWithoutAnExtraFrame() {
        listOf(0L to 0, 99L to 0, 100L to 1, 299L to 1, 300L to 2,
            400L to 3, 699L to 3, 700L to 0, 800L to 1, 1400L to 0).forEach { (time, frame) ->
            assertEquals("time=$time", frame, thinking.frameAt(time))
        }
    }

    @Test fun rejectsInvalidAtlasesTimingAndMissingOrDuplicateDuration() {
        listOf(thinking.copy(columns = 0), thinking.copy(rows = 9),
            thinking.copy(frameDurations = listOf(100)), thinking.copy(frameDurations = List(5) { 100 }),
            thinking.copy(frameDurations = listOf(0, 100)), thinking.copy(frameDurations = listOf(100, 2001)),
            thinking.copy(sizeDp = 400), thinking.copy(imageBase64 = ""),
            thinking.copy(labelTemplate = "干饭中"), thinking.copy(labelTemplate = "{duration}{duration}"),
            thinking.copy(labelTemplate = "干饭\n{duration}")).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                GoPluginFormat.decode(GoPluginFormat.encode(plugin.copy(thinking = invalid)), 10010)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            GoPluginFormat.decode(GoPluginFormat.encode(plugin.copy(minAppVersion = 10009)), 10010)
        }
    }

    @Test fun onlyThinkingExtensionsConflictAndSafeModeReturnsDefault() {
        assertTrue(GoPluginStore.overlaps(plugin, plugin.copy(id = "test.other")))
        assertFalse(GoPluginStore.overlaps(plugin, plugin.copy(thinking = null, pet = GoPet())))
        assertFalse(GoPluginStore.overlaps(plugin, plugin.copy(thinking = null, background = GoBackground())))
        val state = GoPluginState(installed = listOf(InstalledGoPlugin(plugin, true)))
        assertEquals(thinking, state.active().single().thinking)
        assertTrue(state.copy(safeMode = true).active().isEmpty())
        assertTrue(state.copy(installed = listOf(InstalledGoPlugin(plugin, false))).active().isEmpty())
    }

    @Test fun videoTimingPreservesEveryFrameAndRequiresNewPlayer() {
        val durations = List(158) { i ->
            Math.round((i + 1) * 1000.0 / 24).toInt() - Math.round(i * 1000.0 / 24).toInt()
        } + 40
        val animation = thinking.copy(columns = 13, rows = 13, frameDurations = durations)
        val video = plugin.copy(minAppVersion = 10011, thinking = animation)
        assertEquals(video, GoPluginFormat.decode(GoPluginFormat.encode(video), 10011))
        var time = 0L
        durations.forEachIndexed { index, duration ->
            assertEquals(index, animation.frameAt(time))
            assertEquals(index, animation.frameAt(time + duration - 1))
            time += duration
        }
        assertEquals(6623L, time)
        assertEquals(0, animation.frameAt(time))
        assertThrows(IllegalArgumentException::class.java) { GoPluginFormat.decode(GoPluginFormat.encode(video), 10010) }
        listOf(video.copy(minAppVersion = 10010),
            video.copy(thinking = animation.copy(columns = 17)),
            video.copy(thinking = animation.copy(frameDurations = listOf(29, 42))))
            .forEach { invalid ->
                assertThrows(IllegalArgumentException::class.java) { GoPluginFormat.decode(GoPluginFormat.encode(invalid), 10011) }
            }
    }
}
