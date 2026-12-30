package io.github.hakunm.deepseekharness.ui

import android.content.Context
import io.github.hakunm.deepseekharness.local.LocalAttachment
import io.github.hakunm.deepseekharness.local.LocalMessage
import io.github.hakunm.deepseekharness.local.LocalTaskMode
import io.github.hakunm.deepseekharness.local.LocalProvider
import io.github.hakunm.deepseekharness.local.LocalProviderStore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], shadows = [SessionTestProviderStore::class])
class LocalSessionArchiveTest {
    private lateinit var context: Context
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs get() = context.getSharedPreferences("pocket_local_mode", Context.MODE_PRIVATE)

    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        prefs.edit().clear().commit()
        context.getSharedPreferences("phone_agent_consent", 0).edit().clear().commit()
        File(context.filesDir, "local_conversations").deleteRecursively()
        File(context.filesDir, "pocket/project").mkdirs()
    }

    private fun normalized(list: List<LocalSession>, ctrl: LocalModeController? = null): List<LocalSession> =
        list.map { s ->
            val hydrated = ctrl?.hydrateSessionIfNeeded(s.id) ?: s
            hydrated.copy(updatedAt = 0L)
        }.sortedBy { it.id }

    private fun session(id: String, archived: Boolean = false): LocalSession = LocalSession(
        id = id, title = "Saved $id", model = "model", workspace = "project",
        messages = listOf(LocalMessage("user", "Original prompt"), LocalMessage("assistant", "Reply")),
        taskMode = LocalTaskMode.Workspace, pinned = true, archived = archived,
    )

    private fun seed(sessions: List<LocalSession>, current: String?, legacy: List<LocalMessage> = emptyList()) {
        File(context.filesDir, "local_conversations").deleteRecursively()
        prefs.edit().clear().putString("sessions", json.encodeToString(sessions))
            .putString("current_session", current).putString("messages", json.encodeToString(legacy)).commit()
    }

    @Test fun archiveCurrentPreservesContentFilesAndMetadataWithoutCreatingSession() {
        val file = File(context.filesDir, "pocket/project/kept.txt").apply { writeText("keep me") }
        val attachment = LocalAttachment("file", file.name, "text/plain", file.length(), file.path)
        val original = session("local-a").let { it.copy(messages = it.messages +
            LocalMessage("assistant", "File", attachments = listOf(attachment))) }
        seed(listOf(original), original.id)
        val controller = LocalModeController(context)
        controller.renameSession(original.id, "Custom name")
        controller.archiveSession(original.id)
        val expected = original.copy(title = "Custom name", customTitle = true, archived = true)
        assertEquals(normalized(listOf(expected)), normalized(controller.sessions, controller))
        assertNull(controller.currentId)
        assertTrue(controller.messages.isEmpty())
        assertEquals("keep me", file.readText())
        val restored = LocalModeController(context)
        assertEquals(normalized(listOf(expected)), normalized(restored.sessions, restored))
        assertNull(restored.currentId)
        assertTrue(restored.messages.isEmpty())
        restored.newSession()
        assertEquals(normalized(listOf(expected)), normalized(restored.sessions, restored))
        assertNull(restored.currentId)
        restored.switchSession(original.id)
        assertNull(restored.currentId)
    }

    @Test fun archiveInactiveKeepsCurrentAndItsRenamedPinnedMetadataThroughSaves() {
        val current = session("local-b")
        val inactive = session("local-a")
        seed(listOf(current, inactive), current.id)
        val controller = LocalModeController(context)
        controller.renameSession(current.id, "Renamed")
        controller.togglePinned(current.id)
        controller.archiveSession(inactive.id)
        controller.feedback(1, "like")
        assertEquals(current.id, controller.currentId)
        assertEquals("Original prompt", controller.messages.first().content)
        val savedCurrent = controller.sessions.single { it.id == current.id }
        assertEquals("Renamed", savedCurrent.title)
        assertFalse(savedCurrent.pinned)
        assertTrue(savedCurrent.customTitle)
        assertFalse(savedCurrent.archived)
        assertEquals(inactive.copy(archived = true), controller.hydrateSessionIfNeeded(inactive.id)!!.copy(updatedAt = 0L))
        val restored = LocalModeController(context)
        assertEquals(normalized(controller.sessions, controller), normalized(restored.sessions, restored))
        assertEquals(controller.messages, restored.messages)
        assertEquals(current.id, restored.currentId)
        restored.newSession()
        restored.switchSession(current.id)
        assertEquals(savedCurrent.copy(updatedAt = 0L), restored.sessions.single { it.id == current.id }.copy(updatedAt = 0L))
    }

    @Test fun staleArchivedOrMissingCurrentCannotMigrateLegacyMessages() {
        val archived = session("local-a", archived = true)
        for (current in listOf(archived.id, "deleted", null)) {
            seed(listOf(archived), current, archived.messages)
            val controller = LocalModeController(context)
            assertNull(controller.currentId)
            assertTrue(controller.messages.isEmpty())
            assertEquals(normalized(listOf(archived)), normalized(controller.sessions, controller))
            val reloaded = LocalModeController(context)
            assertEquals(normalized(listOf(archived)), normalized(reloaded.sessions, reloaded))
        }
        seed(emptyList(), "deleted", archived.messages)
        assertTrue(LocalModeController(context).sessions.isEmpty())
    }

    @Test fun legacyMessagesMigrateOnceWhenNoSessionStoreExists() {
        val messages = session("legacy").messages
        prefs.edit().putString("messages", json.encodeToString(messages)).commit()
        val controller = LocalModeController(context)
        assertEquals(messages, controller.sessions.single().messages)
        assertEquals(controller.sessions.single().id, controller.currentId)
        val reloaded = LocalModeController(context)
        assertEquals(normalized(controller.sessions, controller), normalized(reloaded.sessions, reloaded))
    }

    @Test fun deletionSkipsArchivesAndDoesNotResurrectDeletedCurrent() {
        val archived = session("local-z", archived = true)
        val current = session("local-b")
        val next = session("local-a")
        seed(listOf(archived, current, next), current.id)
        val controller = LocalModeController(context)
        controller.deleteSession(current.id)
        assertEquals(next.id, controller.currentId)
        assertEquals(next.messages, controller.messages)
        assertEquals(normalized(listOf(archived, next)), normalized(controller.sessions, controller))
        controller.deleteSession(next.id)
        assertNull(controller.currentId)
        assertTrue(controller.messages.isEmpty())
        val reloaded = LocalModeController(context)
        assertEquals(normalized(listOf(archived)), normalized(reloaded.sessions, reloaded))
        controller.deleteSession(archived.id)
        assertTrue(LocalModeController(context).sessions.isEmpty())
    }
}

/** Only provider credentials are shadowed; session storage uses real Android preferences. */
@Implements(LocalProviderStore::class, isInAndroidSdk = false)
class SessionTestProviderStore {
    @Implementation fun __constructor__(context: Context) = Unit
    @Implementation fun load(): List<LocalProvider> = emptyList()
    @Implementation fun seedIfEmpty(): List<LocalProvider> = emptyList()
}
