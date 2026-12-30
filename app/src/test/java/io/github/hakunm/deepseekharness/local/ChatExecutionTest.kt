package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import android.app.NotificationManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
@OptIn(ExperimentalCoroutinesApi::class)
class ChatExecutionTest {
    @Test fun serviceShowsNotificationAndCancellationOnlyStopsOwnedRun() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val service = Robolectric.buildService(ChatExecutionService::class.java).create()
        val completed = mutableSetOf<String>()
        val cancelled = mutableSetOf<String>()
        val gates = (1..5).associate { "test-$it" to CompletableDeferred<Unit>() }
        try {
            gates.forEach { (id, gate) ->
                assertTrue(ChatExecution.submit(context, id) {
                    ChatExecution.onCancel(id) { cancelled += id }
                    try { gate.await(); completed += id } finally { cancelled += "$id-cleanup" }
                })
            }
            assertFalse(ChatExecution.submit(context, "sixth") { fail("Sixth run was executed") })
            runCurrent()
            assertTrue(Shadows.shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.isNotEmpty())
            ChatExecution.cancel("test-2")
            runCurrent()
            assertEquals(setOf("test-2", "test-2-cleanup"), cancelled)
            assertEquals(4, ChatExecution.slots.ids().size)
            gates.filterKeys { it != "test-2" }.values.forEach { it.complete(Unit) }
            runCurrent()
            assertEquals(setOf("test-1", "test-3", "test-4", "test-5"), completed)
            assertTrue(ChatExecution.slots.ids().isEmpty())
        } finally {
            gates.keys.forEach { ChatExecution.cancel(it) }
            runCurrent()
            service.destroy()
            Dispatchers.resetMain()
        }
    }
}
