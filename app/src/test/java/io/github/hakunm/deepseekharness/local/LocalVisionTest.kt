package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class LocalVisionTest {
    private fun image(id: String) = LocalAttachment(id, "$id.png", "image/png", 10, "/images/$id.png")
    private val model = LocalModelCatalog.find("gemma-4-e4b-q4_k_m")!!

    @Test fun projectorMetadataIsPinnedAndDoesNotCollideAcrossRepositories() {
        val projectors = LocalVisionCatalog.projectors
        assertEquals(3, projectors.size)
        assertEquals(3, projectors.map { it.storageFileName }.distinct().size)
        projectors.forEach {
            assertTrue(it.fileName.startsWith("mmproj-") && it.fileName.endsWith(".gguf"))
            assertTrue(it.isProjector)
            assertTrue(it.revision.matches(Regex("[a-f0-9]{40}")))
            assertTrue(it.sha256!!.matches(Regex("[a-f0-9]{64}")))
            assertTrue(it.url.endsWith("/${it.revision}/${it.fileName}"))
            assertEquals(it.url.replace("huggingface.co", "hf-mirror.com"), it.mirrorUrl)
            assertTrue(LocalVisionCatalog.isProjectorFile(it.storageFileName))
        }
        assertEquals(
            "ddf46c21d7078e95338cfc22306b19b276a29a5ad089023449dd54d4b6170a51",
            projectors.first { it.id == "gemma-4-e4b-vision" }.sha256,
        )
    }

    @Test fun pairingSurvivesSerializationAndRejectsWrongRevision() {
        val installed = LocalModel("installed", "Renamed by user", "/models/${model.fileName}", model.sizeBytes, 1,
            catalogId = model.id, template = model.template)
        val restored = Json.decodeFromString<LocalModel>(Json.encodeToString(installed))
        assertEquals(LocalVisionCatalog.forModel(model), LocalVisionCatalog.forModel(restored))
        assertEquals(LocalVisionCatalog.forModel(model), LocalVisionCatalog.forModel(restored.copy(catalogId = null)))
        assertNull(LocalVisionCatalog.forModel(model.copy(revision = "different")))
        assertNull(LocalVisionCatalog.forModel(LocalModelCatalog.find("qwen3-0.6b")!!))
        val failure = runCatching { LocalVisionCatalog.requirePath(restored) }.exceptionOrNull()!!
        assertTrue(failure.message!!.contains("下载"))
        assertTrue(failure.message!!.contains("990372672"))
    }

    @Test fun imageOnlyAndHistoricalImagesPreserveTurnOrderInPrompt() {
        val a = image("first")
        val b = image("second")
        val routed = LocalVisionInput.route(listOf(
            LocalMessage("user", "", attachments = listOf(a)),
            LocalMessage("assistant", "a cat"),
            LocalMessage("user", "Compare", attachments = listOf(b)),
        ), true)
        assertEquals(listOf(a, b), routed.images)
        val prompt = LocalLlamaCppClient().buildPrompt(LocalChatTemplates.GEMMA4, routed.messages)
        assertEquals(2, Regex(Regex.escape(LocalVisionInput.MARKER)).findAll(prompt).count())
        assertTrue(prompt.contains("<|turn>user\n<__media__><turn|>"))
        assertTrue(prompt.contains("<|turn>user\nCompare\n<__media__><turn|>"))
    }

    @Test fun attachmentsAreNeverSilentlyDropped() {
        val withImage = listOf(LocalMessage("user", "Describe", attachments = listOf(image("a"))))
        assertTrue(runCatching { LocalVisionInput.route(withImage, false) }.isFailure)
        val audio = image("audio").copy(mimeType = "audio/wav")
        assertTrue(runCatching { LocalVisionInput.route(listOf(LocalMessage("user", "Listen", attachments = listOf(audio))), true) }.isFailure)
        val document = image("doc").copy(mimeType = "text/plain", textContent = "Extracted document text")
        val routed = LocalVisionInput.route(listOf(LocalMessage("user", "Read", attachments = listOf(document))), false)
        assertTrue(routed.messages.single().content.contains("Extracted document text"))
        assertTrue(runCatching { LocalVisionInput.route(listOf(LocalMessage("user", LocalVisionInput.MARKER)), true) }.isFailure)
        assertTrue(runCatching { LocalVisionInput.route(listOf(LocalMessage("user", "", attachments = List(5) { image("$it") })), true) }.isFailure)
    }

    @Test fun familyHierarchyAndSearchKeepQuantVariantsUnderTheirModel() {
        val families = LocalModelCatalog.families()
        assertTrue(families["Qwen"]!!.containsKey("qwen3-0.6b"))
        assertTrue(families["Qwen"]!!.containsKey("qwen3.5-0.8b"))
        assertTrue(families["DeepSeek"]!!.keys.all { it.startsWith("deepseek") })
        assertEquals(59, families.values.sumOf { groups -> groups.values.sumOf { it.size } })
        val matches = LocalModelCatalog.families("Gemma 模型 E4B Q3_K_M")
        assertEquals(listOf("Gemma"), matches.keys.toList())
        assertEquals("gemma-4-e4b-q3_k_m", matches.values.single().values.single().single().id)
        assertTrue(LocalModelCatalog.families("Qwen", true).values.flatMap { it.values.flatten() }
            .all { it.sizeBytes <= 2L * 1024 * 1024 * 1024 })
    }
}
