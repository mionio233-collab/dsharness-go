package io.github.hakunm.deepseekharness.automation

import android.content.Context
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class AutomationPersistenceTest {
    private lateinit var context: Context
    private fun coldStore(): AutomationStore = AutomationStore::class.java.getDeclaredConstructor(Context::class.java)
        .apply { isAccessible = true }.newInstance(context)
    private fun task() = AutomationTask(title = "Review", prompt = "Review files", providerId = "p", model = "m")
    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        File(context.filesDir, "automations.json").delete()
        File(context.filesDir, "automations.json.bak").delete()
        context.getSharedPreferences("mobile_automation_tasks", 0).edit().clear().commit()
    }
    @Test fun taskAndHistorySurviveColdLoadAndDeletion() {
        val store = coldStore()
        val task = task()
        store.save(task)
        val run = store.claim(task.id, task.revision, false)!!.second
        assertNull(store.claim(task.id, task.revision, true))
        store.finish(run.id, RunStatus.Succeeded)
        store.delete(task.id)
        val restored = coldStore().state.value
        assertTrue("Restored tasks: ${restored.tasks}; disk: ${File(context.filesDir, "automations.json").readText()}", restored.tasks.isEmpty())
        assertEquals(RunStatus.Succeeded, restored.runs.single().status)
        assertEquals("Review files", restored.runs.single().messages.single().content)
    }
    @Test fun disabledAndObsoleteWorkCannotClaimTask() {
        val store = coldStore()
        val task = task().copy(enabled = false)
        store.save(task)
        assertNull(store.claim(task.id, task.revision, false))
        assertNull(store.claim(task.id, "old revision", true))
        assertNotNull(store.claim(task.id, task.revision, true))
    }
    @Test fun legacyTemplatesArePreservedAndNeverScheduledUnbound() {
        context.getSharedPreferences("mobile_automation_tasks", 0).edit()
            .putString("tasks", """[{"id":"old","title":"Saved","prompt":"Keep this","workspace":"project","sessionId":"chat"}]""").commit()
        val task = coldStore().state.value.tasks.single()
        assertEquals("old", task.id)
        assertEquals("Keep this", task.prompt)
        assertEquals("project", task.workspace)
        assertFalse(task.enabled)
        assertTrue(task.providerId.isEmpty())
    }
    @Test fun corruptDataCannotBeOverwritten() {
        val file = File(context.filesDir, "automations.json")
        file.writeText("broken data")
        val store = coldStore()
        assertNotNull(store.loadError)
        assertTrue(runCatching { store.save(task()) }.isFailure)
        assertEquals("broken data", file.readText())
    }
    @Test fun calendarReconciliationKeepsOneRequestAndChainsSuccessor() = kotlinx.coroutines.runBlocking {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val task = task().copy(schedule = TaskSchedule.Weekly, wallTime = "09:00", timeZone = "UTC", weekdays = setOf(1, 5))
        val scheduler = AutomationScheduler(context)
        val manager = WorkManager.getInstance(context)
        val name = "automation-calendar-${task.id}-${task.revision}"
        scheduler.reconcile(listOf(task))
        scheduler.reconcile(listOf(task))
        assertEquals(1, manager.getWorkInfosForUniqueWork(name).get().size)
        scheduler.scheduleNext(task)
        val work = manager.getWorkInfosForUniqueWork(name).get()
        assertEquals(2, work.size)
        assertEquals(setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED), work.map { it.state }.toSet())
        scheduler.cancel(task.id)
        assertTrue(manager.getWorkInfosForUniqueWork(name).get().all { it.state == WorkInfo.State.CANCELLED })
        val edited = task.copy(revision = "edited")
        scheduler.schedule(edited)
        assertEquals(1, manager.getWorkInfosForUniqueWork("automation-calendar-${task.id}-edited").get().size)
    }
    @Test fun calendarAndImageApprovalSurviveColdLoad() {
        val task = task().copy(schedule = TaskSchedule.Weekly, wallTime = "22:15", timeZone = "Europe/Paris",
            weekdays = setOf(2, 7), allowImageGeneration = true)
        coldStore().save(task)
        assertEquals(task, coldStore().state.value.tasks.single())
    }
    @Test fun schedulingIsUniqueAndCancelStopsQueuedWork() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val task = task().copy(schedule = TaskSchedule.Interval, intervalMinutes = 15,
            firstRunAt = System.currentTimeMillis() + 3_600_000)
        val scheduler = AutomationScheduler(context)
        val manager = WorkManager.getInstance(context)
        scheduler.schedule(task, replace = false)
        scheduler.schedule(task, replace = false)
        val scheduled = manager.getWorkInfosForUniqueWork("automation-${task.id}").get()
        assertEquals(1, scheduled.size)
        assertEquals(WorkInfo.State.ENQUEUED, scheduled.single().state)
        scheduler.cancel(task.id)
        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoById(scheduled.single().id).get()!!.state)
    }
}
