package io.github.hakunm.deepseekharness.ui

import android.content.Context
import io.github.hakunm.deepseekharness.local.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], shadows = [SessionTestProviderStore::class])
class LocalPermissionExecutionTest {
    private val defaultNative = setOf("phone_system_action", "get_current_location", "get_weather", "get_device_status", "read_calendar_events")

    private val context get() = RuntimeEnvironment.getApplication() as Context
    private val prefs get() = context.getSharedPreferences("pocket_local_mode", 0)
    private val session = LocalSession("bound", "Bound", "model", taskMode = LocalTaskMode.Smart)

    @Test fun executionCloneCreationDoesNotRevokeCaptureOrPublishStartupChanges() {
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
            .grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val capture = org.robolectric.Robolectric.buildService(io.github.hakunm.deepseekharness.agent.ScreenCaptureService::class.java).create()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val facade = LocalModeController(context)
            val before = io.github.hakunm.deepseekharness.agent.ScreenCaptureService.state.value
            val factory = facade.executionSnapshotFactory(session.id, session)
            repeat(3) { factory(scope) }
            assertEquals(before, io.github.hakunm.deepseekharness.agent.ScreenCaptureService.state.value)
            assertSame(capture.get(), io.github.hakunm.deepseekharness.agent.ScreenCaptureService.getInstance())
        } finally { scope.cancel(); capture.destroy() }
    }

    @Test fun fullAndAutoReviewAuthorizeOrdinaryToolsWithoutApproval() {
        val names = LocalTaskScope.workspaceTools + LocalTaskScope.phoneTools + "http_get" + LocalTaskScope.webSearchTool + LocalTaskScope.imageTool
        for (mode in listOf(LocalPermission.Full, LocalPermission.AutoReview)) {
            for (name in names) {
                assertTrue("$mode $name", mode.allows(name))
                assertFalse("$mode $name", mode.needsConfirmation(name))
            }
            assertEquals(LocalTaskScope.workspaceTools + "http_get" + LocalTaskScope.webSearchTool + defaultNative + LocalTaskScope.imageTool,
                LocalTaskScope.offered(LocalTaskMode.Smart, mode, true, false, true))
            assertFalse(LocalTaskScope.canExecute("phone_action", names, LocalTaskMode.Smart, mode, true, false, true))
            assertFalse(LocalTaskScope.canExecute("http_get", names, LocalTaskMode.Workspace, mode, true, false, true))
        }
        for (name in names) {
            assertEquals(name in LocalPermission.READ_ONLY_TOOLS, LocalPermission.ReadOnly.allows(name))
            assertFalse(LocalPermission.ReadOnly.needsConfirmation(name))
            assertEquals(name in LocalTaskScope.workspaceTools, LocalPermission.WorkspaceWrite.allows(name))
            assertEquals(name in LocalPermission.WORKSPACE_WRITE_TOOLS, LocalPermission.WorkspaceWrite.needsConfirmation(name))
        }
    }

    @Test fun defaultRestorationAndDelayedRunCopyUseEffectivePermission() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            prefs.edit().clear().commit()
            // 默认权限为「自动」。
            assertEquals(LocalPermission.Auto, LocalModeController(context).permission)
            // 旧版遗留的 AutoReview 在读取时迁移为 Full。
            prefs.edit().clear().putString("permission", LocalPermission.AutoReview.name).commit()
            assertEquals(LocalPermission.Full, LocalModeController(context).permission)
            for (mode in LocalPermission.selectable) {
                prefs.edit().clear().putString("permission", mode.name).commit()
                val facade = LocalModeController(context)
                assertEquals(mode, facade.permission)
                val createRun = facade.executionSnapshotFactory(session.id, session)
                // Simulate a queued run starting after a different persisted mode is selected.
                prefs.edit().putString("permission", LocalPermission.AutoReview.name).commit()
                val run = createRun(scope)
                assertEquals(mode, run.permission)
                assertEquals(LocalTaskMode.Smart, run.taskMode)
                assertEquals(session.id, run.currentId)
                assertEquals(mode.allows("http_get"), run.permission.allows("http_get"))
                assertEquals(mode.needsConfirmation("write_file"), run.permission.needsConfirmation("write_file"))
            }
        } finally { scope.cancel() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun concurrentSnapshotsStayIsolatedAndPermissionChangeCancelsBothRuns() {
        prefs.edit().clear().putString("permission", LocalPermission.Full.name).commit()
        val facade = LocalModeController(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fullFactory = facade.executionSnapshotFactory("full", session.copy(id = "full"))
            facade.updatePermission(LocalPermission.WorkspaceWrite)
            val workspaceFactory = facade.executionSnapshotFactory("workspace", session.copy(id = "workspace", taskMode = LocalTaskMode.Workspace))
            facade.updatePermission(LocalPermission.AutoReview)
            val full = fullFactory(scope)
            val workspace = workspaceFactory(scope)
            assertEquals(LocalPermission.Full, full.permission)
            assertEquals(LocalPermission.WorkspaceWrite, workspace.permission)
            assertEquals(LocalTaskMode.Workspace, workspace.taskMode)
            assertTrue(full.permission.allows("http_get"))
            assertFalse(workspace.permission.allows("http_get"))
            assertFalse(full.permission.needsConfirmation("write_file"))
            assertTrue(workspace.permission.needsConfirmation("write_file"))
            val fullJob = Job()
            val workspaceJob = scope.async { awaitApproval(workspace, LocalToolCall("write", "write_file", "{}")) }
            assertEquals("write_file", workspace.pendingApproval?.name)
            assertFalse(workspaceJob.isCompleted)
            setField(full, "streamJob", fullJob); setField(workspace, "streamJob", workspaceJob)
            @Suppress("UNCHECKED_CAST")
            val runs = facade.javaClass.getDeclaredField("running").apply { isAccessible = true }
                .get(facade) as MutableMap<String, LocalModeController>
            runs["full"] = full; runs["workspace"] = workspace
            facade.updatePermission(LocalPermission.ReadOnly)
            assertTrue(fullJob.isCancelled); assertTrue(workspaceJob.isCancelled)
            assertNull(workspace.pendingApproval)
            assertEquals(LocalPermission.ReadOnly, facade.permission)
            assertEquals(LocalPermission.ReadOnly, LocalModeController(context).permission)
            // Cancellation revokes existing tasks; mutable UI state does not silently rebind them.
            assertEquals(LocalPermission.Full, full.permission)
            assertEquals(LocalPermission.WorkspaceWrite, workspace.permission)
        } finally { scope.cancel() }
    }

    @Test fun workspaceApprovalAllowsOrDeniesOnlyTheWaitingCallAndClearsPrompt() = runBlocking {
        prefs.edit().clear().putString("permission", LocalPermission.WorkspaceWrite.name).commit()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val run = LocalModeController(context, scope)
            for (allow in listOf(true, false)) {
                val call = LocalToolCall("write-$allow", "write_file", "{}")
                val waiting = scope.async { awaitApproval(run, call) }
                assertEquals(call, run.pendingApproval)
                assertFalse(waiting.isCompleted)
                if (allow) run.approveTool() else run.denyTool()
                assertEquals(allow, waiting.await())
                assertNull(run.pendingApproval)
            }
        } finally { scope.cancel() }
    }

    private suspend fun awaitApproval(run: LocalModeController, call: LocalToolCall): Boolean =
        kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn { continuation ->
            run.javaClass.getDeclaredMethod("awaitApproval", LocalToolCall::class.java,
                kotlin.coroutines.Continuation::class.java).apply { isAccessible = true }
                .invoke(run, call, continuation)
        }

    private fun setField(target: Any, name: String, value: Any) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }
}
