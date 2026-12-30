package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Base64

class AttachmentImageTypeTest {
    @Test fun rasterSignaturesAndDocumentsAreDistinct() {
        assertEquals("image/jpeg", sniffImageMime(byteArrayOf(-1, -40, -1)))
        assertEquals("image/png", sniffImageMime(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)))
        assertEquals("image/webp", sniffImageMime("RIFF0000WEBP".toByteArray()))
        assertEquals("image/gif", sniffImageMime("GIF89a".toByteArray()))
        assertNull(sniffImageMime("%PDF-1.7".toByteArray()))
        assertNull(sniffImageMime("ordinary text".toByteArray()))
        assertNull(sniffImageMime(byteArrayOf(-119, 80)))
        assertNull(sniffImageMime(byteArrayOf()))
    }

    @Test fun legacyImageRecognitionPreservesPersistedMetadataAndBytes() {
        val file = File.createTempFile("915600", ".bin")
        val bytes = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
        try {
            file.writeBytes(bytes)
            val image = LocalAttachment("id", "915600", "application/octet-stream", bytes.size.toLong(), file.absolutePath)
            val message = LocalMessage("user", "仔细描述这张照片", attachments = listOf(image))
            val restored = Json.decodeFromString<LocalMessage>(Json.encodeToString(message))
            assertEquals(message, restored)
            assertEquals("image/png", restored.attachments.single().withDetectedLegacyImageType().mimeType)
            assertEquals("application/octet-stream", restored.attachments.single().mimeType)
            assertArrayEquals(bytes, file.readBytes())
            file.writeText("%PDF-1.7")
            assertEquals(image, image.withDetectedLegacyImageType())
            file.delete()
            assertEquals(image, image.withDetectedLegacyImageType())
        } finally { file.delete() }
    }
}
