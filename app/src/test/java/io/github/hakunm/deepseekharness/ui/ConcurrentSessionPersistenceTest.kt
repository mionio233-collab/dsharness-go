package io.github.hakunm.deepseekharness.ui

import android.content.Context
import io.github.hakunm.deepseekharness.local.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], shadows = [SessionTestProviderStore::class])
class ConcurrentSessionPersistenceTest {
    private fun set(target: Any, name: String, value: Any?) {
        target.javaClass.getDeclaredMethod("set" + name.replaceFirstChar { it.uppercase() },
            when (name) { "messages" -> List::class.java; "currentId" -> String::class.java; else -> Boolean::class.javaPrimitiveType!! })
            .apply { isAccessible = true }.invoke(target, value)
    }
    @Test fun firstTaskPublicationRefreshesCurrentAndBackgroundTitlesAndPreservesCustomMetadata() {
        val context = RuntimeEnvironment.getApplication() as Context
        val prefs = context.getSharedPreferences("pocket_local_mode", 0)
        prefs.edit().clear().putString("sessions", Json.encodeToString(listOf(
            LocalSession("a", "新会话", "model"),
            LocalSession("b", "新会话", "model")
        ))).putString("current_session", "a").commit()
        val controller = LocalModeController(context)
        // The first send checkpoints user history before streaming starts.
        set(controller, "messages", listOf(LocalMessage("user", "画一只猫")))
        controller.javaClass.getDeclaredMethod("saveSessions").apply { isAccessible = true }.invoke(controller)
        assertEquals("画一只猫", controller.sessions.first { it.id == "a" }.title)
        assertEquals("画一只猫", LocalModeController(context).sessions.first { it.id == "a" }.title)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val owned = LocalModeController(context, scope)
        fun publish(id: String, task: String, reply: String) {
            set(owned, "currentId", id)
            set(owned, "messages", listOf(LocalMessage("user", task), LocalMessage("assistant", reply)))
            controller.javaClass.getDeclaredMethod("publishRun", LocalModeController::class.java)
                .apply { isAccessible = true }.invoke(controller, owned)
        }
        publish("a", "画一只猫", "streaming")
        assertEquals("画一只猫", controller.sessions.first { it.id == "a" }.title)
        assertEquals("画一只猫", controller.currentTitle)
        controller.switchSession("b")
        publish("a", "画一只猫", "completed")
        assertEquals("b", controller.currentId)
        assertEquals("新会话", controller.currentTitle)
        publish("b", "第二个任务", "streaming")
        assertEquals("第二个任务", controller.sessions.first { it.id == "b" }.title)
        controller.renameSession("a", "我的自定义标题")
        controller.togglePinned("a")
        controller.archiveSession("a")
        publish("a", "画一只猫", "late completed")
        val saved = controller.sessions.first { it.id == "a" }
        assertEquals("我的自定义标题", saved.title)
        assertTrue(saved.customTitle); assertTrue(saved.pinned); assertTrue(saved.archived)
        val reload = LocalModeController(context)
        assertEquals(saved.title, reload.sessions.first { it.id == "a" }.title)
        assertEquals(saved.customTitle, reload.sessions.first { it.id == "a" }.customTitle)
        assertEquals(saved.pinned, reload.sessions.first { it.id == "a" }.pinned)
        assertEquals(saved.archived, reload.sessions.first { it.id == "a" }.archived)
        assertEquals(saved.messages, reload.hydrateSessionIfNeeded("a")?.messages)
        assertEquals("第二个任务", reload.sessions.first { it.id == "b" }.title)
        controller.renameSession("b", "当前自定义")
        assertEquals("当前自定义", controller.currentTitle)
        publish("b", "第二个任务", "completed")
        assertEquals("当前自定义", controller.sessions.first { it.id == "b" }.title)
        scope.cancel()
    }

    @Test fun navigationAndLateCheckpointsPreserveCorrectSession() {
        val context = RuntimeEnvironment.getApplication() as Context
        val prefs = context.getSharedPreferences("pocket_local_mode", 0)
        prefs.edit().clear().putString("sessions", Json.encodeToString(listOf(
            LocalSession("a", "A", "model", messages = listOf(LocalMessage("user", "A"))),
            LocalSession("b", "B", "model", messages = listOf(LocalMessage("user", "B")))
        ))).putString("current_session", "a").commit()
        val controller = LocalModeController(context)
        set(controller, "busy", true)
        controller.switchSession("b")
        assertEquals("b", controller.currentId)
        assertEquals("B", controller.messages.first().content)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val owned = LocalModeController(context, scope)
        set(owned, "currentId", "a")
        set(owned, "messages", listOf(LocalMessage("user", "A"), LocalMessage("assistant", "late A", runStatus = "completed", elapsedMillis = 534000)))
        controller.javaClass.getDeclaredMethod("publishRun", LocalModeController::class.java).apply { isAccessible = true }.invoke(controller, owned)
        assertEquals("b", controller.currentId)
        assertEquals("B", controller.messages.first().content)
        assertEquals("late A", controller.sessions.first { it.id == "a" }.messages.last().content)
        set(controller, "busy", true)
        controller.newSession()
        assertNull(controller.currentId)
        assertFalse(controller.busy)
        val reloaded = LocalModeController(context)
        assertEquals("late A", reloaded.hydrateSessionIfNeeded("a")?.messages?.last()?.content)
        assertEquals("B", reloaded.hydrateSessionIfNeeded("b")?.messages?.first()?.content)
        scope.cancel()
    }
}
