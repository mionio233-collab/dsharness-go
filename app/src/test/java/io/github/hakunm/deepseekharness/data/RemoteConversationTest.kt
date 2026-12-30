package io.github.hakunm.deepseekharness.data

import java.io.File
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteConversationTest {
    @get:Rule val temp = TemporaryFolder()
    private fun history(seq: Int, more: Boolean = false) = ChatHistory(listOf(HistoryEntry(SessionEvent("turn/start", seq, 1, Json.parseToJsonElement("{}")))), more)

    @Test fun cachedHistoriesSurviveRestartAndRemainIsolatedByComputerAndDevice() {
        val dir = temp.newFolder()
        RemoteConversationCache(dir, "pc-a:device-a").put("same-session-id", 10, history(1))
        assertEquals(10L, RemoteConversationCache(dir, "pc-a:device-a").get("same-session-id")!!.revision)
        assertNull(RemoteConversationCache(dir, "pc-b:device-a").get("same-session-id"))
        assertNull(RemoteConversationCache(dir, "pc-a:device-b").get("same-session-id"))
        val cache = RemoteConversationCache(dir, "pc-a:device-a")
        cache.retain(emptySet())
        assertNull(cache.get("same-session-id"))
    }

    @Test fun tailMergeRetainsOlderPagesAndDeduplicatesCommittedEvents() {
        val full = history(1).copy(events = history(1).events + history(2).events)
        val next = full.mergeTail(history(2, true).copy(events = history(2).events + history(3).events))
        assertEquals(listOf(1, 2, 3), next.events.map { it.event.seq })
        assertFalse(next.hasMore)
    }

    @Test fun retainedCacheSurvivesRepeatedReconnectsAndProcessRestarts() {
        val dir = temp.newFolder()
        val sessions = (1..69).map { ChatSession("s$it", "root", "/", it.toLong(), false, false) }
        val initial = RemoteConversationCache(dir, "pc:device")
        sessions.forEach { initial.put(it.id, it.updatedAt, history(1)) }
        initial.put("deleted", 1, history(1))
        repeat(3) {
            val cache = RemoteConversationCache(dir, "pc:device")
            cache.retain(sessions.map { it.id }.toSet())
            assertTrue(cache.sessionsNeedingSync(sessions).isEmpty())
            assertNull(cache.get("deleted"))
        }
    }

    @Test fun syncPlanIncludesOnlyNewChangedOrRunningParentSessions() {
        val cache = RemoteConversationCache(temp.newFolder(), "pc:device")
        val unchanged = ChatSession("same", "root", "/", 10, false, false)
        cache.put("same", 10, history(1))
        cache.put("changed", 9, history(1))
        cache.put("running", 10, history(1))
        val sessions = listOf(unchanged, unchanged.copy(id = "changed"),
            unchanged.copy(id = "running", running = true), unchanged.copy(id = "new"),
            unchanged.copy(id = "child", origin = "subagent"), unchanged.copy(id = "new"))
        assertEquals(listOf("changed", "running", "new"), cache.sessionsNeedingSync(sessions).map { it.id })
    }

    @Test fun mediaCacheIsBoundToTheConversationRevision() {
        val cache = RemoteConversationCache(temp.newFolder(), "computer")
        cache.put("s", 1, history(1))
        cache.putAsset("s", "a.svg", FileContent("<svg/>".toByteArray(), "", "image/svg+xml"))
        assertEquals("<svg/>", String(cache.asset("s", "a.svg")!!.bytes))
        cache.put("s", 2, history(2))
        assertNull(cache.asset("s", "a.svg"))
    }

    @Test fun remoteTurnsHaveOneProcessAndNoRepeatedUsageCards() {
        val items = listOf(
            ChatDisplayItem("u", 1, ChatItemKind.USER, body = "Question"),
            ChatDisplayItem("a", 2, ChatItemKind.ASSISTANT, reasoningBody = "think", usageTokens = 10),
            ChatDisplayItem("tool", 3, ChatItemKind.TOOL, title = "Read", body = "file.txt"),
            ChatDisplayItem("b", 4, ChatItemKind.ASSISTANT, body = "Answer", reasoningBody = "done", usageTokens = 20),
        )
        val result = remoteConversationItems(items)
        assertEquals(listOf(ChatItemKind.USER, ChatItemKind.REASONING, ChatItemKind.ASSISTANT), result.map { it.kind })
        assertEquals("think\n\nRead · file.txt\n\ndone", result[1].body)
        assertNull(result[1].usageTokens)
        assertEquals("Answer", result[2].body)
    }

    @Test fun mediaReferencesIncludeWindowsPathsSvgAndStoredAttachments() {
        val id = "a".repeat(64)
        assertEquals(listOf("C:/work/a.svg", "attachment:$id.png"), conversationImageReferences("![chart](<C:/work/a.svg>)\n![image](attachment:$id.png)"))
        assertEquals(emptyList<String>(), conversationImageReferences("[beauty-bicycle.svg](beauty-bicycle.svg)\n[preview.png](preview.png)"))
    }

    @Test fun serverModesFollowTheAppLanguageWithoutChangingTheRoutingId() {
        val preset = AgentPreset("planner-id", "Plan", "Plan things", "system", true, true)
        assertEquals("规划模式", preset.localized("zh-CN").name)
        assertEquals("planner-id", preset.localized("zh-CN").id)
        assertEquals(preset, preset.localized("en"))
    }

    @Test fun completeSyncWalksEveryHistoryPageAndSendsAppLanguage() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"events":[{"event":{"seq":3,"type":"turn/end","time":1,"data":{}}}],"hasMore":true}"""))
            server.enqueue(MockResponse().setBody("""{"events":[{"event":{"seq":1,"type":"turn/start","time":1,"data":{}}}],"hasMore":false}"""))
            server.start()
            val client = DshClient(server.url("/").toString(), "token", language = { "zh-CN" })
            assertEquals(listOf(1, 3), client.completeHistory("s").events.map { it.event.seq })
            assertEquals("zh-CN", server.takeRequest().getHeader("Accept-Language"))
            assertTrue(server.takeRequest().path!!.contains("beforeSeq=3"))
        }
    }

    @Test fun droppedReadCanRecoverButEditWritesAreNeverReplayed() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            server.enqueue(MockResponse().setBody("""{"events":[],"hasMore":false}"""))
            server.start()
            val http = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
            val client = DshClient(server.url("/").toString(), "token", http)
            assertFalse(client.history("s").hasMore)
            assertEquals(2, server.requestCount)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            assertThrows(java.io.IOException::class.java) { client.editLatest("s", 1, "changed") }
            assertEquals(3, server.requestCount)
            http.connectionPool.evictAll()
        }
    }

    @Test fun imageReadIsBoundedAndHandlesShortBodies() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("<svg/>").setHeader("Content-Type", "image/svg+xml"))
            server.start()
            val content = DshClient(server.url("/").toString(), "token").readChatAsset("s", "chart.svg")
            assertEquals("<svg/>", String(content.bytes))
            assertEquals("image/svg+xml", content.contentType)
        }
    }

    @Test fun reconnectCatchupDoesNotLeaveAGapWhenSeveralPagesWereMissed() {
        MockWebServer().use { server ->
            fun page(seqs: List<Int>, more: Boolean) = "{\"events\":[" + seqs.joinToString(",") { "{\"event\":{\"seq\":$it,\"type\":\"turn/start\",\"time\":1,\"data\":{}}}" } + "],\"hasMore\":$more}"
            server.enqueue(MockResponse().setBody(page(listOf(5, 6), true)))
            server.enqueue(MockResponse().setBody(page(listOf(3, 4), true)))
            server.enqueue(MockResponse().setBody(page(listOf(1, 2), false)))
            server.start()
            val result = DshClient(server.url("/").toString(), "token").syncHistory("s", history(1).copy(events = history(1).events + history(2).events))
            assertEquals(listOf(1, 2, 3, 4, 5, 6), result.events.map { it.event.seq })
            assertFalse(result.hasMore)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun cacheKeepsABoundedRamWorkingSet() {
        val dir = temp.newFolder()
        val cache = RemoteConversationCache(dir, "pc:device")
        repeat(8) { cache.put("s$it", it.toLong(), history(it + 1)) }
        assertTrue(cache.memoryEntries() <= RemoteConversationCache.MEMORY_ENTRIES)
        // Evicted histories are still readable from disk.
        assertEquals(0L, cache.get("s0")!!.revision)
        assertTrue(cache.memoryEntries() <= RemoteConversationCache.MEMORY_ENTRIES)
    }

    @Test fun legacyUnboundedCacheLayoutIsDiscardedOnce() {
        val dir = temp.newFolder()
        RemoteConversationCache(dir, "pc:device").put("s", 1, history(1))
        val folder = dir.listFiles()!!.single()
        File(folder, RemoteConversationCache.FORMAT_FILE).delete()
        File(folder, "legacy-full-history.json").writeText("{\"revision\":1}")
        val fresh = RemoteConversationCache(dir, "pc:device")
        assertFalse(File(folder, "legacy-full-history.json").exists())
        assertNull(fresh.get("s"))
        assertTrue(File(folder, RemoteConversationCache.FORMAT_FILE).exists())
    }

    @Test fun bulkSyncPreviewIsBoundedAndOlderPagesStayLoadable() {
        fun page(seqs: List<Int>, more: Boolean) = "{\"events\":[" + seqs.joinToString(",") { "{\"event\":{\"seq\":$it,\"type\":\"turn/start\",\"time\":1,\"data\":{}}}" } + "],\"hasMore\":$more}"
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(page(listOf(2, 3), true)))
            server.start()
            val preview = DshClient(server.url("/").toString(), "token").syncHistory("s", null, maxPages = 1, pageSize = 5)
            assertEquals(listOf(2, 3), preview.events.map { it.event.seq })
            assertTrue(preview.hasMore)
            assertEquals(1, server.requestCount)
            assertTrue(server.takeRequest().path.orEmpty().contains("maxMessages=5"))
        }
    }

    @Test fun cachedPreviewDoesNotRedownloadOlderPagesOnRefresh() {
        fun page(seqs: List<Int>, more: Boolean) = "{\"events\":[" + seqs.joinToString(",") { "{\"event\":{\"seq\":$it,\"type\":\"turn/start\",\"time\":1,\"data\":{}}}" } + "],\"hasMore\":$more}"
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(page(listOf(2, 3), true)))
            server.start()
            val cached = ChatHistory(listOf(history(2).events.first(), history(3).events.first()), true)
            val result = DshClient(server.url("/").toString(), "token").syncHistory("s", cached, maxPages = 5)
            assertEquals(listOf(2, 3), result.events.map { it.event.seq })
            assertTrue(result.hasMore)
            assertEquals(1, server.requestCount)
        }
    }
}
