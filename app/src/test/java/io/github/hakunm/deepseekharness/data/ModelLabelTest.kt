package io.github.hakunm.deepseekharness.data

import org.junit.Assert.*
import org.junit.Test

class ModelLabelTest {
    @Test fun releaseBadgeDoesNotDependOnContextMetadata() {
        val model = ModelView("deepseek-flash", "DeepSeek-V4.1-Flash")
        for (provider in listOf("deepseek-official", "deepseek-account")) {
            assertEquals("1017", modelLabel(provider, model).release)
            assertEquals("1017", modelLabel(provider, model.copy(contextWindow = 1_048_576)).release)
        }
    }

    @Test fun otherModelsAndProvidersKeepTheirCatalogIdentity() {
        val model = ModelView("deepseek-flash", "DeepSeek-V4.1-Flash", contextWindow = 1_048_576)
        assertNull(modelLabel("custom", model).release)
        assertNull(modelLabel("deepseek-account", model.copy(id = "deepseek-v4-pro")).release)
        assertNull(modelLabel("deepseek-account", model.copy(name = "Next Flash")).release)
        assertEquals("Next Flash", modelLabel("deepseek-account", model.copy(name = "Next Flash")).text)
    }
}
