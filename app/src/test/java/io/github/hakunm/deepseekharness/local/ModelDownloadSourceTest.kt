package io.github.hakunm.deepseekharness.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDownloadSourceTest {
    private val everything: List<CatalogModel> =
        LocalModelCatalog.models + LocalVisionCatalog.projectors + LocalImageModelCatalog.models

    @Test fun everyModelHasOfficialAndMainlandChinaSource() {
        everything.forEach { model ->
            val sources = model.sources
            assertTrue(model.id, ModelDownloadSource.HuggingFace in sources)
            assertTrue(model.id, sources.any { !it.official })
            assertEquals(model.url, model.urlFor(ModelDownloadSource.HuggingFace))
            assertEquals(model.mirrorUrl, model.urlFor(ModelDownloadSource.Mirror))
        }
    }

    @Test fun everyModelIsVerifiedBySha256() {
        everything.forEach { model ->
            val sha = model.expectedSha256
            assertNotNull(model.id, sha)
            assertTrue(model.id, sha!!.matches(Regex("[0-9a-f]{64}")))
            // Hashes pinned directly in a catalog must agree with the registry.
            model.sha256?.let { assertEquals(model.id, it, ModelSourceRegistry.sha256[model.id]) }
        }
        assertEquals(everything.map { it.id }.toSet(), ModelSourceRegistry.sha256.keys)
    }

    @Test fun modelScopeUrlsOnlyForVerifiedEntries() {
        val qwen = LocalModelCatalog.find("qwen3-0.6b")!!
        assertEquals(
            "https://www.modelscope.cn/models/unsloth/Qwen3-0.6B-GGUF/resolve/master/Qwen3-0.6B-Q4_K_M.gguf",
            qwen.modelScopeUrl,
        )
        val sdxs = LocalImageModelCatalog.find("sd-sdxs-512")!!
        assertNull(sdxs.modelScopeUrl)
        assertEquals(listOf(ModelDownloadSource.HuggingFace, ModelDownloadSource.Mirror), sdxs.sources)
        assertTrue(ModelSourceRegistry.modelScope.all { id -> everything.any { it.id == id } })
    }

    @Test fun downloadOrderPutsPreferredFirstThenFallsBack() {
        val qwen = LocalModelCatalog.find("qwen3-0.6b")!!
        assertEquals(
            listOf(ModelDownloadSource.ModelScope, ModelDownloadSource.Mirror, ModelDownloadSource.HuggingFace),
            qwen.downloadOrder(ModelDownloadSource.ModelScope),
        )
        assertEquals(
            listOf(ModelDownloadSource.HuggingFace, ModelDownloadSource.ModelScope, ModelDownloadSource.Mirror),
            qwen.downloadOrder(ModelDownloadSource.HuggingFace),
        )
        // Sources a model lacks are skipped, even when preferred.
        val turbo = LocalImageModelCatalog.find("sd-turbo")!!
        assertEquals(
            listOf(ModelDownloadSource.Mirror, ModelDownloadSource.HuggingFace),
            turbo.downloadOrder(ModelDownloadSource.ModelScope),
        )
    }

    @Test fun persistedSourceNamesStayCompatible() {
        assertEquals(ModelDownloadSource.Mirror, ModelDownloadSource.fromName("Mirror"))
        assertEquals(ModelDownloadSource.HuggingFace, ModelDownloadSource.fromName("HuggingFace"))
        assertEquals(ModelDownloadSource.Default, ModelDownloadSource.fromName(null))
        assertEquals(ModelDownloadSource.Default, ModelDownloadSource.fromName("bogus"))
    }

    @Test fun catalogIsSplitIntoLanguageVisionAndImage() {
        val vision = LocalModelCatalog.families(kind = LocalModelKind.Vision).values.flatMap { it.keys }.toSet()
        assertEquals(setOf("gemma-4-e2b", "gemma-4-e4b", "qwen4-35b-a3b"), vision)
        val language = LocalModelCatalog.families(kind = LocalModelKind.Language).values.flatMap { it.values }.flatten()
        assertTrue(language.isNotEmpty())
        assertTrue(language.none { it.groupId in vision || it.isImageModel })
        assertEquals(
            LocalModelCatalog.models.size,
            language.size + LocalModelCatalog.families(kind = LocalModelKind.Vision).values.sumOf { g -> g.values.sumOf { it.size } },
        )
        LocalImageModelCatalog.models.forEach { assertEquals(LocalModelKind.Image, LocalModelCatalog.kindOf(it)) }
        LocalVisionCatalog.projectors.forEach { assertEquals(LocalModelKind.Vision, LocalModelCatalog.kindOf(it)) }
    }
}
