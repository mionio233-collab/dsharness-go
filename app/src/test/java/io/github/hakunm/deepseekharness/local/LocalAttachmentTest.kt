package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAttachmentTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun imageFlagIsDerivedFromMimeType() {
        assertTrue(LocalAttachment("1", "photo.jpg", "image/jpeg", 12, "/private/photo.jpg").isImage)
        assertFalse(LocalAttachment("2", "report.pdf", "application/pdf", 12, "/private/report.pdf").isImage)
    }

    @Test
    fun oldLocalMessageJsonGetsEmptyAttachments() {
        val oldJson = """
            {"role":"user","content":"hello","toolCallId":null,"toolCallsJson":null}
        """.trimIndent()

        val message = json.decodeFromString<LocalMessage>(oldJson)

        assertEquals("hello", message.content)
        assertTrue(message.attachments.isEmpty())
    }

    @Test
    fun persistedAttachmentContainsPrivatePathAndNoInlineBase64Payload() {
        val message = LocalMessage(
            role = "user",
            content = "describe this",
            attachments = listOf(
                LocalAttachment(
                    id = "attachment-1",
                    name = "photo.jpg",
                    mimeType = "image/jpeg",
                    sizeBytes = 4,
                    localPath = "/data/data/example/files/chat_attachments/attachment-1.jpg",
                ),
            ),
        )

        val serialized = json.encodeToString(message)

        assertTrue(serialized.contains("chat_attachments/attachment-1.jpg"))
        assertTrue(serialized.contains("\"mimeType\":\"image/jpeg\""))
        assertFalse(serialized.contains("data:image/jpeg;base64"))
        assertFalse(serialized.contains("base64"))
        assertEquals(message, json.decodeFromString<LocalMessage>(serialized))
    }
}
