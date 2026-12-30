package io.github.hakunm.deepseekharness.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.local.LocalMessage
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalWorkspaceTest {
    @get:Rule val compose = createComposeRule()
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "workspace-test-${UUID.randomUUID()}-"
    private val directory = File(base.cacheDir, prefix).apply { mkdirs() }
    private val preferenceNames = mutableSetOf<String>()
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = prefix + name
            preferenceNames += isolated
            return base.getSharedPreferences(isolated, mode)
        }
    }

    private fun controller(): LocalModeController {
        check(base.packageName.endsWith(".workspacetest")) {
            "Run only with -PdshWorkspaceTestIsolation=true; never target the regular app"
        }
        return LocalModeController(context)
    }

    @After fun cleanup() {
        preferenceNames.forEach { base.deleteSharedPreferences(it) }
        directory.deleteRecursively()
    }

    @Test fun createsFolderAndBindsNewChatWithoutApi() {
        val local = controller()
        assertFalse(local.active)
        assertNull(local.createWorkspace("My project"))
        assertTrue("My project" in local.workspaces)
        assertTrue(local.sessions.isEmpty())
        local.newSession()
        val id = local.currentId
        assertEquals("My project", local.sessions.single().workspace)
        assertEquals(File(local.sandboxRoot, "My project").canonicalFile, local.activeWorkspaceDir().canonicalFile)
        val reopened = controller()
        assertEquals(id, reopened.currentId)
        assertEquals("My project", reopened.activeWorkspace)
    }

    @Test fun selectingFolderPersistsClearAndPreservesPreviousSession() {
        val original = LocalSession("old-sandbox", "Saved conversation", "", messages = listOf(LocalMessage("user", "Keep this conversation")))
        context.getSharedPreferences("pocket_local_mode", Context.MODE_PRIVATE).edit()
            .putString("sessions", Json.encodeToString(listOf(original)))
            .putString("current_session", original.id).commit()
        val local = controller()
        val sandboxId = local.currentId!!
        assertEquals("Keep this conversation", local.messages.single().content)
        assertNull(local.createWorkspace("First"))
        assertNull(local.currentId)
        val cleared = controller()
        assertNull(cleared.currentId)
        assertTrue(cleared.messages.isEmpty())
        assertEquals("First", cleared.activeWorkspace)
        assertNull(cleared.sessions.single { it.id == sandboxId }.workspace)
        local.newSession()
        val firstId = local.currentId!!
        assertNull(local.createWorkspace("Second"))
        local.newSession()
        assertNotEquals(firstId, local.currentId)
        assertEquals("Second", local.sessions.single { it.id == local.currentId }.workspace)
        local.switchSession(firstId)
        assertEquals("First", local.activeWorkspace)
        assertEquals("First", controller().activeWorkspace)
        local.switchSession(sandboxId)
        assertEquals("Keep this conversation", local.messages.single().content)
        assertNull(local.activeWorkspace)
        assertNull(controller().activeWorkspace)
    }

    @Test fun rejectsDuplicatesInvalidNamesAndEscapingSymlinks() {
        val local = controller()
        assertNull(local.createWorkspace("Project one"))
        assertNotNull(local.createWorkspace("Project one"))
        listOf(".", "..", "../escape", "a/b", "a\\b", "CON", "nul.txt", "bad:", "bad.").forEach {
            assertNotNull(it, local.createWorkspace(it))
        }
        val outside = File(directory, "outside").apply { mkdirs() }
        android.system.Os.symlink(outside.absolutePath, File(local.sandboxRoot, "link").absolutePath)
        local.selectWorkspace("link")
        assertEquals("Project one", local.activeWorkspace)
        local.refreshWorkspaces()
        assertFalse("link" in local.workspaces)
    }

    @Test fun visibleFormCreatesFolderSelectsItAndStartsChat() {
        val local = controller()
        var dismissed = false
        compose.setContent { MaterialTheme { LocalWorkspaceSheet(local) { dismissed = true } } }
        compose.onNodeWithText(context.getString(R.string.local_workspaces_none)).assertIsDisplayed()
        compose.onNodeWithTag("new_workspace_input").performTextInput("New project")
        compose.onNodeWithText(context.getString(R.string.local_create_folder_and_chat)).performClick()
        compose.runOnIdle {
            assertTrue(dismissed)
            assertEquals("New project", local.activeWorkspace)
            assertEquals("New project", local.sessions.single().workspace)
            assertTrue(local.messages.isEmpty())
        }
    }

    @Test fun renameUngroupedAndNamedWorkspaceKeepsSessionBinding() {
        val local = controller()
        local.newSession()
        val id = local.currentId!!
        assertNull(local.renameWorkspace("", "Renamed sandbox"))
        assertEquals("Renamed sandbox", local.sessions.single().workspace)
        assertNull(local.renameWorkspace("Renamed sandbox", "Project renamed"))
        assertEquals("Project renamed", controller().activeWorkspace)
        assertEquals(id, controller().currentId)
    }

    @Test fun visibleLabeledFormCreatesChatAndShowsDuplicateError() {
        val local = controller()
        assertNull(local.createWorkspace("Existing"))
        var dismissed = false
        compose.setContent { MaterialTheme { LocalWorkspaceSheet(local) { dismissed = true } } }
        compose.onNodeWithText(context.getString(R.string.local_workspace_folder_name)).assertIsDisplayed()
        compose.onNodeWithText("Existing").assertIsDisplayed()
        compose.onNodeWithTag("new_workspace_input").performTextInput("Existing")
        compose.onNodeWithText(context.getString(R.string.local_create_folder_and_chat)).performClick()
        compose.onNodeWithText("已存在同名工作区").assertIsDisplayed()
        assertFalse(dismissed)
    }
}
