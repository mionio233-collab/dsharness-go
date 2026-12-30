package io.github.hakunm.deepseekharness.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ChatPresentationTest {
    @Test
    fun keepsReadableConversationRowsAndDropsProtocolLifecycleEvents() {
        val history = ChatHistory(
            events = listOf(
                entry("turn/start", 1, """{"turn":1}"""),
                entry("user/message", 2, """{"content":[{"type":"text","text":"Build the feature"}],"source":{"kind":"user"}}"""),
                entry(
                    "user/message",
                    3,
                    """{"content":[{"type":"text","text":"Injected instructions"}],"source":{"kind":"agent-instructions","changes":[{"path":"AGENTS.md"}]}}""",
                ),
                entry(
                    "assistant/message",
                    4,
                    """{"turn":1,"step":1,"message":{"content":[{"type":"reasoning","text":"Inspect the repository"},{"type":"tool-call","id":"call-1","name":"bash","arguments":"{}"},{"type":"text","text":"The implementation is ready."}]}}""",
                ),
                entry(
                    "tool/call",
                    5,
                    """{"turn":1,"step":1,"callId":"call-1","name":"bash","arguments":"{\"command\":\"pnpm test\",\"description\":\"Run tests\"}"}""",
                    """{"for":"call","view":{"card":"terminal","title":"pnpm test","description":"Run tests"}}""",
                ),
                entry(
                    "tool/call",
                    6,
                    """{"turn":1,"step":1,"callId":"call-2","name":"mystery","arguments":"{raw protocol payload"}""",
                    """{"for":"call","view":{"title":"Safe host title"}}""",
                ),
                entry("step/end", 7, """{"turn":1,"step":1}"""),
                entry("turn/end", 8, """{"turn":1,"reason":{"kind":"completed"}}"""),
            ),
            hasMore = false,
        )

        val items = history.displayItems()

        assertEquals(
            listOf(
                ChatItemKind.USER,
                ChatItemKind.CONTEXT,
                ChatItemKind.ASSISTANT,
                ChatItemKind.TOOL,
                ChatItemKind.TOOL,
            ),
            items.map { it.kind },
        )
        assertEquals("AGENTS.md", items[1].title)
        assertEquals("Inspect the repository", items[2].reasoningBody)
        assertEquals("The implementation is ready.", items[2].body)
        assertEquals("Bash", items[3].title)
        assertEquals("Run tests", items[3].body)
        assertEquals("Safe host title", items[4].body)
        assertFalse(items[4].body.contains("raw protocol payload"))
        assertFalse(items.any { it.body.contains("turn/end") || it.body.contains("sourceEventSeqs") })
    }

    @Test
    fun foldsStableWebSocketDeltasIntoAReadableLiveAssistantMessage() {
        val first = WorkspaceEvent(
            "1",
            "chat.message.delta",
            1,
            json.parseToJsonElement(
                """{"sessionId":"session-1","turn":2,"step":1,"index":0,"kind":"text","text":"实时"}""",
            ),
        ).chatDelta()!!
        val second = WorkspaceEvent(
            "2",
            "chat.message.delta",
            2,
            json.parseToJsonElement(
                """{"sessionId":"session-1","turn":2,"step":1,"index":0,"kind":"text","text":"输出"}""",
            ),
        ).chatDelta()!!

        val live = LiveChatState(first.sessionId, first.turn, first.step).append(first).append(second)

        assertEquals("实时输出", live.displayItems().single().body)
        assertEquals(ChatItemKind.ASSISTANT, live.displayItems().single().kind)
        assertEquals(2, live.revision)
    }

    @Test
    fun readsTodoAndPermissionControlsFromSessionProjections() {
        val history = ChatHistory(
            events = emptyList(),
            hasMore = false,
            projections = json.parseToJsonElement(
                """{"values":{"todos":[{"content":"Inspect API","status":"completed"},{"content":"Build UI","status":"in_progress"}],"permissions":{"currentValue":"workspace-write","options":[{"value":"read-only","name":"Read Only"},{"value":"workspace-write","name":"Workspace Write","description":"Write inside the workspace"},{"value":"danger-full-access","name":"Full access"}]}}}""",
            ),
        )

        assertEquals(listOf("Inspect API", "Build UI"), history.todoItems().map(TodoItem::content))
        assertEquals(listOf("completed", "in_progress"), history.todoItems().map(TodoItem::status))
        val permissions = history.permissionSelect()!!
        assertEquals("workspace-write", permissions.currentValue)
        assertEquals(listOf("read-only", "workspace-write", "danger-full-access"), permissions.options.map(PermissionOption::value))
        assertEquals("Write inside the workspace", permissions.options[1].description)
    }

    @Test
    fun actionsStayHiddenForQueuedAndRunningTurnsUntilAnyTerminalReason() {
        val completed = listOf(
            entry("turn/start", 1, """{"turn":1}"""),
            entry("user/message", 2, """{"content":"old","source":{"kind":"user"}}"""),
            entry("assistant/message", 3, """{"turn":1,"message":{"content":"done"}}"""),
            entry("turn/end", 4, """{"turn":1,"reason":{"kind":"completed"}}"""),
        )
        val queued = completed + entry("user/message", 5, """{"content":"new","source":{"kind":"user"}}""")
        fun visible(events: List<HistoryEntry>) = ChatHistory(events, false).displayItems().map { it.actionsVisible }
        assertEquals(listOf(true, true, false), visible(queued))
        val started = queued + entry("turn/start", 6, """{"turn":2}""")
        assertEquals(listOf(true, true, false), visible(started))
        val partial = started + entry("assistant/message", 7, """{"turn":2,"message":{"content":"partial"}}""") +
            entry("step/end", 8, """{"turn":2,"step":1}""")
        assertEquals(listOf(true, true, false, false), visible(partial))
        assertEquals(5L, ChatHistory(partial, false).displayItems()[2].timestampMillis)
        for (reason in listOf("completed", "cancelled", "failed")) {
            assertEquals(listOf(true, true, true, true), visible(partial +
                entry("turn/end", 9, """{"turn":2,"reason":{"kind":"$reason"}}""")))
        }
        val live = LiveChatState("session", 2, 1, listOf(LiveChatBlock(0, ChatItemKind.ASSISTANT, "partial")))
        assertFalse(live.displayItems().single().actionsVisible)
    }

    @Test
    fun replyUsageMatchesDesktopWholeTurnAggregateAcrossModelSteps() {
        val history = ChatHistory(
            events = listOf(
                entry("turn/start", 1, """{"turn":1}"""),
                entry("user/message", 2, """{"content":"Inspect it","source":{"kind":"user"}}"""),
                entry("step/start", 3, """{"turn":1,"step":1}"""),
                entry(
                    "assistant/message",
                    4,
                    """{"turn":1,"step":1,"usage":{"inputTokens":100,"outputTokens":20,"cacheReadTokens":1000,"cacheWriteTokens":0,"totalTokens":1120},"message":{"content":[{"type":"text","text":"First step"}],"source":{"provider":"deepseek","model":"v4"}}}""",
                ),
                entry("step/end", 5, """{"turn":1,"step":1}"""),
                entry("step/start", 6, """{"turn":1,"step":2}"""),
                entry(
                    "assistant/message",
                    7,
                    """{"turn":1,"step":2,"usage":{"inputTokens":200,"outputTokens":80,"cacheReadTokens":1800,"cacheWriteTokens":0,"totalTokens":2080},"message":{"content":[{"type":"text","text":"Final answer"}],"source":{"provider":"deepseek","model":"v4"}}}""",
                ),
                entry("step/end", 8, """{"turn":1,"step":2}"""),
                entry("turn/end", 9, """{"turn":1,"reason":{"kind":"completed"}}"""),
            ),
            hasMore = false,
        )

        val assistants = history.displayItems().filter { it.kind == ChatItemKind.ASSISTANT }
        assertEquals(listOf(null, 3200L), assistants.map { it.usageTokens })
        val usage = assistants.last().turnUsage!!
        assertEquals(3200L, usage.totalTokens)
        assertEquals(300L, usage.inputTokens)
        assertEquals(100L, usage.outputTokens)
        assertEquals(2800L, usage.cacheReadTokens)
        assertEquals(0L, usage.cacheWriteTokens)
        assertEquals("deepseek", usage.provider)
        assertEquals("v4", usage.model)
    }

    @Test
    fun incompleteTurnDoesNotPublishAPartialUsageTotal() {
        val history = ChatHistory(
            events = listOf(
                entry("turn/start", 1, """{"turn":1}"""),
                entry("user/message", 2, """{"content":"Still running","source":{"kind":"user"}}"""),
                entry("step/start", 3, """{"turn":1,"step":1}"""),
                entry(
                    "assistant/message",
                    4,
                    """{"turn":1,"step":1,"usage":{"inputTokens":10,"outputTokens":2,"cacheReadTokens":100,"cacheWriteTokens":0,"totalTokens":112},"message":{"content":"Partial"}}""",
                ),
            ),
            hasMore = false,
        )

        assertEquals(null, history.displayItems().last().usageTokens)
    }

    @Test
    fun presentEventAddsDesktopStyleDeliveryFilesToTheFinalReply() {
        val history = ChatHistory(
            events = listOf(
                entry("turn/start", 1, """{"turn":1}"""),
                entry("user/message", 2, """{"content":"Build it","source":{"kind":"user"}}"""),
                entry(
                    "deliverables/presented",
                    3,
                    """{"turn":1,"callId":"call-1","files":[{"path":"C:\\work\\index.html","description":"动画网页"},{"path":"C:\\work\\preview.png","description":"完整预览图"}]}""",
                ),
                entry(
                    "assistant/message",
                    4,
                    """{"turn":1,"step":1,"message":{"content":[{"type":"text","text":"Done"}]}}""",
                ),
                entry("turn/end", 5, """{"turn":1,"reason":{"kind":"completed"}}"""),
            ),
            hasMore = false,
        )

        val files = history.displayItems().last().deliveredFiles
        assertEquals(listOf("C:\\work\\index.html", "C:\\work\\preview.png"), files.map { it.path })
        assertEquals(listOf("动画网页", "完整预览图"), files.map { it.description })
    }

    @Test
    fun failedToolResultAppearsAsAnErrorInTheProcessChain() {
        val history = ChatHistory(
            events = listOf(
                entry("turn/start", 1, """{"turn":1}"""),
                entry("user/message", 2, """{"content":"Read it","source":{"kind":"user"}}"""),
                entry("tool/call", 3, """{"turn":1,"step":1,"callId":"call-1","name":"read","arguments":"{\"file_path\":\"missing.md\"}"}"""),
                entry(
                    "tool/result",
                    4,
                    """{"turn":1,"step":1,"message":{"toolCallId":"call-1","isError":true,"content":[{"type":"text","text":"Error: file not found"}]}}""",
                ),
                entry("assistant/message", 5, """{"turn":1,"step":1,"message":{"content":[{"type":"text","text":"Done"}]}}"""),
                entry("turn/end", 6, """{"turn":1,"reason":{"kind":"completed"}}"""),
            ),
            hasMore = false,
        )

        val process = remoteConversationItems(history.displayItems()).last { it.kind == ChatItemKind.REASONING }
        val error = process.processEntries.single { it.isError }
        assertEquals(ProcessEntryKind.READ, error.kind)
        assertEquals("Error: file not found", error.detail)
    }

    private fun entry(type: String, seq: Int, data: String, view: String? = null) = HistoryEntry(
        event = SessionEvent(type, seq, seq.toLong(), json.parseToJsonElement(data)),
        view = view?.let(json::parseToJsonElement),
    )

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
