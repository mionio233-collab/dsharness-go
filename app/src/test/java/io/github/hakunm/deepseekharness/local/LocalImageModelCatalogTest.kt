package io.github.hakunm.deepseekharness.local

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalImageModelCatalogTest {
    @Test
    fun `image models are pinned, verified and never chat models`() {
        val ids = LocalImageModelCatalog.models.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        LocalImageModelCatalog.models.forEach { model ->
            assertTrue(model.isImageModel)
            assertFalse(model.isProjector)
            assertEquals(40, model.revision.length)
            assertEquals(64, model.sha256?.length)
            assertTrue(model.sizeBytes > 0)
            // Prefixed storage keeps them out of the chat model scan.
            assertEquals("${model.id}-${model.fileName}", model.storageFileName)
            assertTrue(LocalImageModelCatalog.isImageModelFile(model.storageFileName))
            assertTrue(model.url.contains(model.revision))
        }
        assertTrue(LocalModelCatalog.models.none { it.isImageModel })
        assertFalse(LocalImageModelCatalog.isImageModelFile("Qwen3-1.7B-Q4_K_M.gguf"))
    }

    @Test
    fun `distilled models use one to four steps without guidance`() {
        val turbo = LocalImageModelCatalog.find("sd-turbo")!!.imageSpec!!
        val sdxs = LocalImageModelCatalog.find("sd-sdxs-512")!!.imageSpec!!
        assertEquals(1f, turbo.cfgScale)
        assertTrue(turbo.steps in 1..4)
        assertEquals(1, sdxs.steps)
        assertEquals(1f, sdxs.cfgScale)
        assertNull(LocalImageModelCatalog.find("missing"))
    }

    @Test
    fun `native result header is validated`() {
        val pixels = 2 * 3 * 3
        val raw = ByteBuffer.allocate(12 + pixels).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(2).putInt(3).putInt(3).array()
        assertEquals(Triple(2, 3, 3), StableDiffusionBridge.decodeHeader(raw))
        val truncated = raw.copyOf(raw.size - 1)
        assertTrue(runCatching { StableDiffusionBridge.decodeHeader(truncated) }.isFailure)
    }
}
