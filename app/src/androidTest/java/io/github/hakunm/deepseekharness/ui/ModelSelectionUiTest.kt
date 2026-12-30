package io.github.hakunm.deepseekharness.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.data.*
import io.github.hakunm.deepseekharness.local.*
import io.github.hakunm.deepseekharness.ui.theme.DeepSeekHarnessTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ModelSelectionUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = ViewModelStore()
    @Before fun isolate() { check(context.packageName.endsWith(".workspacetest")) }
    @After fun cleanup() { store.clear() }

    @Test fun onlineReleaseBadgeAndMaxRemainVisibleAtNarrowWidthWithoutContextMetadata() {
        val vm = HarnessViewModel(context.applicationContext as Application)
        store.put("model-fixture", vm)
        val model = ModelView("deepseek-flash", "DeepSeek-V4.1-Flash", reasoning = ModelReasoning(
            listOf("off", "low", "high", "max").map { ModelReasoningEffort(it, it.replaceFirstChar(Char::uppercase)) }, "high"))
        compose.setContent { DeepSeekHarnessTheme { Column(Modifier.width(300.dp)) {
            ModelRow("deepseek-account", model, true, ModelSelection("deepseek-account", model.id, "max"), vm::selectModel)
        } } }
        compose.onNodeWithText("1017").assertIsDisplayed()
        compose.onNodeWithText("Max").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("1048").assertDoesNotExist()
    }

    @Test fun localOfficialMenuCanSelectMaxAndDoesNotOfferUnsupportedMedium() {
        val provider = LocalProvider("fixture", "DeepSeek", LocalProtocol.OpenAI, "https://api.deepseek.com/v1", "")
        var result = "High"
        compose.setContent { DeepSeekHarnessTheme {
            var selected by remember { mutableStateOf("High") }
            Column(Modifier.width(300.dp)) {
                ModelReleaseBadge(provider.modelLabel("deepseek-flash").release!!)
                LocalReasoningMenu(provider.reasoningEfforts("deepseek-flash"), selected) { result = it; selected = it }
            }
        } }
        compose.onNodeWithText("1017").assertIsDisplayed()
        compose.onNodeWithText("Medium").assertDoesNotExist()
        compose.onNodeWithText("Max").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("Max", result) }
        compose.onNodeWithText("Off").assertIsDisplayed()
    }
}
