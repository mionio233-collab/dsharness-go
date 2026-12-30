package io.github.hakunm.deepseekharness.ui

import org.junit.Assert.*
import org.junit.Test
import io.github.hakunm.deepseekharness.local.LocalMessage
import io.github.hakunm.deepseekharness.local.localDisplayItems
import io.github.hakunm.deepseekharness.data.*

class ReasoningPreviewTest {
    private fun remotePreview(items: List<ChatDisplayItem>): String? {
        val process = remoteConversationItems(items).lastOrNull { it.kind == ChatItemKind.REASONING } ?: return null
        return reasoningPreviewLine(process.reasoningBody, process.streaming, false)
    }

    @Test fun remoteStreamUpdatesTheCollapsedPreviewAfterEachDelta() {
        val history = listOf(
            ChatDisplayItem("u", 1, ChatItemKind.USER, body = "Question"),
            ChatDisplayItem("tool", 2, ChatItemKind.TOOL, title = "Read", body = "file.txt"),
        )
        val first = LiveChatState("session", 1, 2).append(ChatDelta("session", 1, 2, 0, ChatItemKind.REASONING, "先检查文件"))
        assertEquals("先检查文件", remotePreview(history + first.displayItems()))
        val next = first.append(ChatDelta("session", 1, 2, 0, ChatItemKind.REASONING, "\n找到原因，正在修改\n"))
        assertEquals("找到原因，正在修改", remotePreview(history + next.displayItems()))
        assertTrue(remoteConversationItems(history + next.displayItems()).last().body.contains("Read · file.txt"))
    }

    @Test fun remotePreviewStopsWhenAnswerArrivesOrStreamIsCommitted() {
        val live = ChatDisplayItem("live", 1, ChatItemKind.ASSISTANT, reasoningBody = "最新思考", streaming = true, actionsVisible = false)
        assertEquals("最新思考", remotePreview(listOf(live)))
        assertNull(remotePreview(listOf(live.copy(body = "回答正文"))))
        assertNull(remotePreview(listOf(live.copy(streaming = false, actionsVisible = true))))
    }

    @Test fun remotePreviewNeverSubstitutesToolLogsOrAnEarlierModelStep() {
        val previous = ChatDisplayItem("old", 1, ChatItemKind.ASSISTANT, reasoningBody = "旧步骤", actionsVisible = false)
        val tool = ChatDisplayItem("tool", 2, ChatItemKind.TOOL, body = "文件读取结果", actionsVisible = false)
        assertNull(remotePreview(listOf(previous, tool)))
        val next = ChatDisplayItem("next", 3, ChatItemKind.ASSISTANT, streaming = true, actionsVisible = false)
        assertNull(remotePreview(listOf(previous, tool, next)))
    }

    @Test fun usesLastNonBlankActualLine() {
        assertEquals("最新思考", reasoningPreviewLine("第一行\n最新思考\n  ", true, false))
        assertNull(reasoningPreviewLine(null, true, false))
        assertNull(reasoningPreviewLine(" \n", true, false))
    }
    @Test fun hidesOnBodyStopOrCompletion() {
        assertNull(reasoningPreviewLine("最新思考", true, true))
        assertNull(reasoningPreviewLine("最新思考", false, false))
    }
    @Test fun projectionDoesNotUseSyntheticProgressAsReasoning() {
        val messages = listOf(LocalMessage("user", "hello"), LocalMessage("assistant", "", reasoningContent = "真实思考"))
        val item = messages.localDisplayItems(true).last()
        assertEquals("真实思考", item.latestReasoning)
        assertTrue(item.process.contains("正在处理"))
        assertEquals("真实思考", reasoningPreviewLine(item.latestReasoning, item.streaming, false))
        val next = (messages + LocalMessage("assistant", "正文")).localDisplayItems(true).last()
        assertNull(reasoningPreviewLine(next.latestReasoning, next.streaming, next.message.content.isNotBlank()))
    }

    @Test fun remoteProcessBuildsAChronologicalActionChain() {
        val process = remoteConversationItems(listOf(
            ChatDisplayItem("user", 1, ChatItemKind.USER, body = "Find it"),
            ChatDisplayItem("think", 2, ChatItemKind.ASSISTANT,
                reasoningBody = "Inspect the market files\n\nThen read the runtime", actionsVisible = false),
            ChatDisplayItem("search", 3, ChatItemKind.TOOL, title = "Search", body = "lookup"),
            ChatDisplayItem("read", 4, ChatItemKind.TOOL, title = "Read", body = "C:\\\\Users\\\\example\\\\dsh.md"),
            ChatDisplayItem("answer", 5, ChatItemKind.ASSISTANT, body = "Done", actionsVisible = true),
        )).last { it.kind == ChatItemKind.REASONING }

        assertEquals(
            listOf(ProcessEntryKind.THINK, ProcessEntryKind.THINK,
                ProcessEntryKind.SEARCH, ProcessEntryKind.READ),
            process.processEntries.map { it.kind },
        )
        assertEquals("lookup", process.processEntries[2].detail)
    }

    @Test fun processFiltersInjectedContextAndRecognizesSkillProviderAndAgentActions() {
        val reasoning = reasoningProcessEntries(
            "Current runtime context. This snapshot\nCurrent working directory: C:\\work\nActual thought\n<system-reminder>\nAnother thought",
        )
        assertEquals(listOf("Actual thought", "Another thought"), reasoning.map { it.detail })
        assertEquals(ProcessEntryKind.SKILL, toolProcessEntry("skill", "cordis-plugin-development").kind)
        assertEquals(ProcessEntryKind.INSPECT, toolProcessEntry("cordis_inspect_list", "{}").kind)
        assertEquals(ProcessEntryKind.AGENT, toolProcessEntry("list_agents", "{}").kind)
    }

    @Test fun liveToolActionsJoinTheStreamingProcessChainAndPreview() {
        val live = LiveChatState("s", 1, 1)
            .append(ChatDelta("s", 1, 1, 0, ChatItemKind.REASONING, "Need to inspect"))
            .appendAction("s", 1, 1, toolProcessEntry("skill", "cordis-plugin-development"))
            .appendAction("s", 1, 1, toolProcessEntry("read", "C:\\work\\missing.md"))
        val process = remoteConversationItems(
            listOf(ChatDisplayItem("u", 1, ChatItemKind.USER, body = "Find it")) + live.displayItems(),
        ).last { it.kind == ChatItemKind.REASONING }
        assertEquals(
            listOf(ProcessEntryKind.THINK, ProcessEntryKind.SKILL, ProcessEntryKind.READ),
            process.processEntries.map { it.kind },
        )
        assertEquals("Need to inspect", reasoningPreviewLine(process.reasoningBody, process.streaming, false))
    }
}
