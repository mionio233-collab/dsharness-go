package io.github.hakunm.deepseekharness.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.*
import io.github.hakunm.deepseekharness.ui.theme.DeepSeekHarnessTheme
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RemoteConversationUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val models = ViewModelStore()

    @Before fun isolate() { check(context.packageName.endsWith(".workspacetest")) }
    @After fun cleanup() { models.clear() }

    private fun event(type: String, seq: Int, data: String) = HistoryEntry(SessionEvent(type, seq, 1, Json.parseToJsonElement(data)))
    private fun show() {
        val vm = HarnessViewModel(context.applicationContext as Application)
        models.put("remote", vm)
        val history = ChatHistory(listOf(
            event("turn/start", 0, """{"turn":1}"""),
            event("user/message", 1, """{"source":{"kind":"user"},"content":[{"type":"text","text":"Show the fixture chart"}]}"""),
            event("assistant/message", 2, """{"message":{"content":[{"type":"reasoning","text":"Inspect the fixture"}]}}"""),
            event("tool/call", 3, """{"name":"read","arguments":"{\"path\":\"fixture.svg\"}"}"""),
            event("assistant/message", 4, """{"message":{"content":[{"type":"text","text":"Chart ready.\n```svg\n<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 300 120'><rect width='300' height='120' fill='#dbeafe'/><circle cx='70' cy='60' r='35' fill='#2563eb'/><text x='130' y='68' font-size='24'>SVG OK</text></svg>\n```"}]}}"""),
            event("turn/end", 5, """{"turn":1}"""),
        ), false)
        val state = HarnessState(restoring = false, connected = true, selectedSessionId = "fixture", history = history,
            device = DeviceView("phone", "Fixture", listOf("chat.read", "chat.write"), listOf("root")),
            sessions = listOf(ChatSession("fixture", "root", "", 1, false, false, title = "Remote fixture", workspaceTitle = "Hidden folder")))
        compose.setContent { DeepSeekHarnessTheme { ChatScreen(state, vm, wide = false, onConnect = {}) } }
    }

    @Test fun hidesBreadcrumbAndCollapsesTheProcessIntoOneEntry() {
        show()
        compose.onNodeWithText("Remote fixture").assertIsDisplayed()
        compose.onNodeWithText("Hidden folder").assertDoesNotExist()
        compose.onNodeWithText("Inspect the fixture", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText(context.getString(R.string.remote_process)).assertCountEquals(1)
        compose.onNodeWithText(context.getString(R.string.remote_process)).performScrollTo().performClick()
        compose.onNodeWithText("Inspect the fixture", substring = true).assertExists()
    }

    @Test fun latestUserMessageOpensTheEditComposerAndRendersInlineSvg() {
        show()
        compose.onNodeWithContentDescription(context.getString(R.string.message_edit)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.remote_edit_notice)).assertIsDisplayed()
        compose.onAllNodesWithText("Show the fixture chart", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithText(context.getString(R.string.message_edit_cancel)).performClick()
        compose.onNodeWithText(context.getString(R.string.remote_edit_notice)).assertDoesNotExist()
        compose.onNodeWithTag("remote-svg-preview").performScrollTo().assertIsDisplayed()
        compose.waitForIdle()
        val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), "remote-conversation-fixture.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screenshot.recycle()
    }
}
