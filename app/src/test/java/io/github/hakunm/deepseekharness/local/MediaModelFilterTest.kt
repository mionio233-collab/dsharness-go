package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaModelFilterTest {
    private val mixed = listOf(
        "doubao-seedance-1-0-pro-250528",
        "doubao-seedance-1-0-lite-t2v",
        "doubao-1-5-pro-32k",
        "MiniMax-Hailuo-02",
        "MiniMax-H3",
        "video-h2-fast",
        "abab6.5s-chat",
        "gpt-4h2o",
        "music-2.6",
        "MiniMax-M1",
    )

    @Test
    fun seedanceKeepsOnlySeedanceModels() {
        assertEquals(
            listOf("doubao-seedance-1-0-pro-250528", "doubao-seedance-1-0-lite-t2v"),
            mixed.filter(MediaModelFilter.video(VideoProtocol.Seedance)),
        )
    }

    @Test
    fun miniMaxKeepsHailuoAndStandaloneH2H3() {
        assertEquals(
            listOf("MiniMax-Hailuo-02", "MiniMax-H3", "video-h2-fast"),
            mixed.filter(MediaModelFilter.video(VideoProtocol.MiniMax)),
        )
    }

    @Test
    fun miniMaxIgnoresH2InsideOtherWords() {
        assertFalse(MediaModelFilter.video(VideoProtocol.MiniMax)("gpt-4h2o"))
        assertFalse(MediaModelFilter.video(VideoProtocol.MiniMax)("abab6.5s-chat"))
    }

    @Test
    fun musicKeepsOnlyMusicModels() {
        assertEquals(listOf("music-2.6"), mixed.filter(MediaModelFilter.music))
    }

    @Test
    fun parsesOpenAiMiniMaxAndArrayFormats() {
        assertEquals(listOf("a", "b"), parseModelIds(Json.parseToJsonElement("""{"data":[{"id":"a"},{"id":"b"}]}""")))
        assertEquals(listOf("m"), parseModelIds(Json.parseToJsonElement("""{"models":[{"model_name":"m"}]}""")))
        assertEquals(listOf("x", "y"), parseModelIds(Json.parseToJsonElement("""["x","y"]""")))
        assertTrue(parseModelIds(Json.parseToJsonElement("""{"error":"bad key"}""")).isEmpty())
    }

    @Test
    fun apiRootStripsTaskEndpoint() {
        assertEquals(
            "https://ark.cn-beijing.volces.com/api/v3",
            apiRoot("https://ark.cn-beijing.volces.com/api/v3/contents/generations/tasks"),
        )
        assertEquals("https://api.minimaxi.com/v1", apiRoot("https://api.minimaxi.com/v1/"))
    }
}
