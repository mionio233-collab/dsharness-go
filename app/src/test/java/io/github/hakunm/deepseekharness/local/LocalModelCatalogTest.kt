package io.github.hakunm.deepseekharness.local

import org.junit.Assert.*
import org.junit.Test

class LocalModelCatalogTest {
    @Test fun catalogHasUniqueStableDownloadIdentitiesAndCompleteFiles() {
        val models = LocalModelCatalog.models
        assertEquals(59, models.size)
        assertEquals(27, models.map { it.groupId }.distinct().size)
        assertEquals(models.size, models.map { it.id }.distinct().size)
        // Store and downloader use bare filenames, so these must also be unique.
        assertEquals(models.size, models.map { it.fileName }.distinct().size)
        models.forEach {
            assertTrue(it.sizeBytes > 0)
            assertTrue(it.fileName.endsWith(".gguf"))
            assertFalse(it.fileName.contains('/'))
            assertFalse(it.fileName.contains("mmproj", true))
            assertFalse(it.fileName.contains("mtp", true))
            assertTrue(it.url.startsWith("https://huggingface.co/${it.repo}/resolve/"))
            assertEquals(it.url.replace("huggingface.co", "hf-mirror.com"), it.mirrorUrl)
            assertEquals(it, LocalModelCatalog.find(it.id))
        }
        assertTrue(ExpandedLocalModels.models.all { it.revision.matches(Regex("[0-9a-f]{40}")) })
    }

    @Test fun legacyIdsAndDownloadLocationsRemainCompatible() {
        val ids = listOf("qwen3-0.6b", "qwen2.5-0.5b", "gemma-3-1b", "llama-3.2-1b",
            "qwen2.5-coder-1.5b", "smollm2-1.7b", "qwen3-1.7b", "qwen2.5-1.5b",
            "gemma-2-2b", "qwen2.5-3b", "llama-3.2-3b", "phi-3.5-mini")
        ids.forEach { id ->
            val model = requireNotNull(LocalModelCatalog.find(id))
            assertEquals("main", model.revision)
            assertEquals("Q4_K_M", model.quantization)
        }
        assertEquals(4977171584L, LocalModelCatalog.find("gemma-4-e4b-q4_k_m")!!.sizeBytes)
    }

    private val client = LocalLlamaCppClient()
    private val history = listOf(LocalMessage("system", "Be concise"), LocalMessage("user", "Hi"),
        LocalMessage("assistant", "Hello"), LocalMessage("user", "Next"))

    @Test fun gemma4UsesNewTokensAndPreservesSystemRole() {
        assertEquals("<bos><|turn>system\nBe concise<turn|>\n<|turn>user\nHi<turn|>\n" +
            "<|turn>model\nHello<turn|>\n<|turn>user\nNext<turn|>\n<|turn>model\n",
            client.buildPrompt(LocalChatTemplates.GEMMA4, history))
        assertEquals(LocalChatTemplates.GEMMA4, LocalChatTemplates.guessFromFileName("gemma-4-E4B-it-Q4_K_M.gguf"))
        assertTrue(client.buildPrompt(LocalChatTemplates.GEMMA, history).contains("<start_of_turn>user\nBe concise\n\nHi"))
    }

    @Test fun deepSeekDistillDoesNotUseQwenChatML() {
        assertEquals("<｜begin▁of▁sentence｜>Be concise<｜User｜>Hi<｜Assistant｜>Hello" +
            "<｜end▁of▁sentence｜><｜User｜>Next<｜Assistant｜><think>\n",
            client.buildPrompt(LocalChatTemplates.DEEPSEEK_R1, history))
    }

    @Test fun mistralUsesInstructionPairsAndSystemInFinalUserTurn() {
        assertEquals("<s>[INST] Hi[/INST] Hello</s>[INST] Be concise\n\nNext[/INST]",
            client.buildPrompt(LocalChatTemplates.MISTRAL, history))
    }

    @Test fun newerTemplatesUseNonThinkingPrefixesAndPhi4Spacing() {
        assertTrue(client.buildPrompt(LocalChatTemplates.QWEN35, history)
            .endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n"))
        val smol = client.buildPrompt(LocalChatTemplates.SMOLLM3, history)
        assertTrue(smol.contains("Reasoning Mode: /no_think"))
        assertTrue(smol.contains("<|im_start|>assistant\n<think>\n\n</think>\nHello<|im_end|>"))
        assertEquals("<|user|>Hi<|end|><|assistant|>",
            client.buildPrompt(LocalChatTemplates.PHI4, listOf(LocalMessage("user", "Hi"))))
    }
}
