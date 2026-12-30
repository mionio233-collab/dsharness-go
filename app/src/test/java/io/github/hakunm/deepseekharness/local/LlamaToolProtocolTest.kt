package io.github.hakunm.deepseekharness.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaToolProtocolTest {
    @Test
    fun `plain reply has no tool calls`() {
        val parsed = LlamaToolProtocol.parse("你好！有什么可以帮你？", "id")
        assertEquals("你好！有什么可以帮你？", parsed.visible)
        assertTrue(parsed.calls.isEmpty())
    }

    @Test
    fun `parses tool call with object arguments and keeps leading text`() {
        val parsed = LlamaToolProtocol.parse(
            "好的，我来画。\n<tool_call>\n{\"name\": \"generate_image\", \"arguments\": {\"prompt\": \"一只猫\"}}\n</tool_call>", "r1")
        assertEquals("好的，我来画。", parsed.visible)
        assertEquals(1, parsed.calls.size)
        assertEquals("r1-0", parsed.calls[0].id)
        assertEquals("generate_image", parsed.calls[0].name)
        assertEquals("{\"prompt\":\"一只猫\"}", parsed.calls[0].arguments)
    }

    @Test
    fun `tolerates missing closing tag, code fences and string arguments`() {
        val parsed = LlamaToolProtocol.parse(
            "<tool_call>```json\n{\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\\\"a.txt\\\"}\"}\n```", "x")
        assertEquals("read_file", parsed.calls.single().name)
        assertEquals("{\"path\":\"a.txt\"}", parsed.calls.single().arguments)
    }

    @Test
    fun `parses multiple calls and skips malformed ones`() {
        val parsed = LlamaToolProtocol.parse(
            "<tool_call>{\"name\":\"list_files\",\"arguments\":{}}</tool_call>\n<tool_call>not json</tool_call>\n" +
                "<tool_call>{\"name\":\"http_get\",\"arguments\":{\"url\":\"https://a.b\"}}</tool_call>", "m")
        assertEquals(listOf("list_files", "http_get"), parsed.calls.map { it.name })
    }

    @Test
    fun `visible text hides partial tool block while streaming`() {
        assertEquals("先查一下", LlamaToolProtocol.visibleText("先查一下\n<tool_call>{\"name\":"))
    }

    @Test
    fun `prompt history renders tool calls and responses as text turns`() {
        val call = LocalToolCall("c1", "generate_image", "{\"prompt\":\"cat\"}")
        val history = listOf(
            LocalMessage("user", "画只猫"),
            LocalMessage("assistant", "", toolCallsJson = LlamaToolProtocol.toolCallsJson(listOf(call))),
            LocalMessage("tool", "image_generated_json:{\"name\":\"x.png\"}", toolCallId = "c1"),
        )
        val prompt = LlamaToolProtocol.promptHistory(history)
        assertEquals(listOf("user", "assistant", "user"), prompt.map { it.role })
        assertTrue(prompt[1].content.contains("<tool_call>") && prompt[1].content.contains("generate_image"))
        assertTrue(prompt[2].content.startsWith("<tool_response>"))
        assertTrue(prompt[2].content.contains("Image generated successfully"))
        // Round-trip: the rendered call parses back to the same tool.
        assertEquals("generate_image", LlamaToolProtocol.parse(prompt[1].content, "r").calls.single().name)
    }
}
