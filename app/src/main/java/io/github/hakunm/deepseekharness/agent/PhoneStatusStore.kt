package io.github.hakunm.deepseekharness.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.util.ArrayDeque

/** Public phases and sanitized task-facing progress; never private model reasoning. */
enum class PhonePhase(val label: String) {
    OBSERVING("Observing"), THINKING("Thinking"), EXECUTING("Executing"),
    AWAITING_APPROVAL("Awaiting approval"), SUCCESS("Success"), FAILURE("Failure"), CANCELLED("Cancelled")
}
enum class PhoneObservationMode { ACCESSIBILITY, VISUAL, HYBRID }
enum class PhoneSource(val label: String) { LOCAL("Local agent"), PREVIEW("Preview · no actions") }
enum class PhoneStatusAction(val label: String) {
    NONE("Task"), OBSERVE("Read screen"), OPEN_APP("Open app"), CLICK("Tap"), LONG_PRESS("Long press"), DRAG("Drag"), SET_TEXT("Enter text"),
    SUBMIT_TEXT("Submit"), SCROLL_FORWARD("Scroll forward"), SCROLL_BACKWARD("Scroll backward"), BACK("Back"), HOME("Home"),
    SWIPE("Swipe"), PATH("Draw"), TAP("Tap");
    companion object { fun fromTool(value: String) = entries.firstOrNull { it.name.lowercase() == value } ?: NONE }
}

data class PhoneStepRecord(
    val timestampMillis: Long,
    val title: String,
    val detail: String,
    val isError: Boolean = false,
)

data class PhoneStatus(
    val token: Long,
    val source: PhoneSource,
    val phase: PhonePhase,
    val action: PhoneStatusAction = PhoneStatusAction.NONE,
    val packageName: String? = null,
    val terminal: Boolean = false,
    val sessionId: String? = null,
    val progressSummary: String? = null,
    val observationMode: PhoneObservationMode = PhoneObservationMode.ACCESSIBILITY,
    val startedAtMillis: Long = System.currentTimeMillis(),
    val paused: Boolean = false,
    val recentSteps: List<PhoneStepRecord> = emptyList(),
) {
    fun presentation(): String = "${phase.label} · ${action.label}\n${progressSummary ?: source.label} · ${packageName ?: "Phone"}"
}

/** Generation fencing makes late completion/cancellation and old hide timers harmless. */
class PhoneStatusStore {
    private val mutable = MutableStateFlow<PhoneStatus?>(null)
    val state = mutable.asStateFlow()
    private var generation = 0L
    private var publicSummary: String? = null

    @Synchronized fun publicProgress(token: Long?, summary: String?) {
        val old = mutable.value ?: return
        if (token != old.token || old.terminal) return
        publicSummary = PhoneProgress.safe(summary)
        mutable.value = old.copy(progressSummary = publicSummary)
    }

    @Synchronized fun begin(source: PhoneSource = PhoneSource.LOCAL, sessionId: String? = null, progressSummary: String? = null): Long {
        val token = ++generation
        publicSummary = null
        PhoneAgentStatus.setPaused(false)
        val initial = PhoneProgress.safe(progressSummary)
        val initialSteps = if (!initial.isNullOrBlank()) {
            listOf(PhoneStepRecord(System.currentTimeMillis(), "开始任务", initial))
        } else emptyList()
        mutable.value = PhoneStatus(
            token = token,
            source = source,
            phase = PhonePhase.THINKING,
            sessionId = sessionId,
            progressSummary = initial,
            startedAtMillis = System.currentTimeMillis(),
            paused = false,
            recentSteps = initialSteps,
        )
        return token
    }

    @Synchronized fun preview(sessionId: String? = null): Long? {
        if (mutable.value?.let { !it.terminal && it.source != PhoneSource.PREVIEW } == true) return null
        val token = begin(PhoneSource.PREVIEW, sessionId, "准备预览三态悬浮控制岛")
        update(token, PhonePhase.OBSERVING, PhoneStatusAction.OBSERVE, "io.github.hakunm.deepseekharness")
        return token
    }

    @Synchronized fun update(token: Long?, phase: PhonePhase, action: PhoneStatusAction? = null, packageName: String? = null, progressSummary: String? = null) {
        val old = mutable.value ?: return
        if (token != old.token || old.terminal) return
        val safePackage = packageName?.takeIf { it.length <= 120 && it.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")) }
        val resolvedAction = action ?: old.action
        val resolvedSummary = publicSummary ?: if (progressSummary == null) old.progressSummary else PhoneProgress.safe(progressSummary)
        val nextSteps = if (!resolvedSummary.isNullOrBlank() &&
            (old.recentSteps.lastOrNull()?.detail != resolvedSummary || resolvedAction != old.action)
        ) {
            val stepTitle = when (phase) {
                PhonePhase.OBSERVING -> "读取界面"
                PhonePhase.EXECUTING -> resolvedAction.label
                PhonePhase.AWAITING_APPROVAL -> "等待确认"
                PhonePhase.FAILURE -> "操作异常"
                else -> "思考规划"
            }
            (old.recentSteps + PhoneStepRecord(
                timestampMillis = System.currentTimeMillis(),
                title = stepTitle,
                detail = resolvedSummary,
                isError = phase == PhonePhase.FAILURE,
            )).takeLast(8)
        } else old.recentSteps

        mutable.value = old.copy(
            phase = phase,
            action = resolvedAction,
            packageName = safePackage ?: old.packageName,
            progressSummary = resolvedSummary,
            paused = PhoneAgentStatus.paused.value,
            recentSteps = nextSteps,
        )
    }

    @Synchronized fun appendStep(token: Long?, title: String, detail: String, isError: Boolean = false) {
        val old = mutable.value ?: return
        if (token != old.token) return
        val safeDetail = PhoneProgress.safe(detail) ?: detail.take(72)
        val updated = (old.recentSteps + PhoneStepRecord(System.currentTimeMillis(), title.take(24), safeDetail, isError)).takeLast(8)
        mutable.value = old.copy(recentSteps = updated)
    }

    @Synchronized fun setPausedFlag(paused: Boolean) {
        val old = mutable.value ?: return
        if (!old.terminal) mutable.value = old.copy(paused = paused)
    }

    @Synchronized fun observationMode(token: Long?, mode: PhoneObservationMode) {
        val old = mutable.value ?: return
        if (token == old.token && !old.terminal) mutable.value = old.copy(observationMode = mode)
    }

    @Synchronized fun finish(token: Long?, phase: PhonePhase) {
        require(phase in setOf(PhonePhase.SUCCESS, PhonePhase.FAILURE, PhonePhase.CANCELLED))
        val old = mutable.value ?: return
        if (old.token != token || old.terminal) return
        PhoneAgentStatus.setPaused(false)
        val endTitle = when (phase) {
            PhonePhase.SUCCESS -> "任务完成"
            PhonePhase.CANCELLED -> "已停止"
            else -> "执行失败"
        }
        val steps = (old.recentSteps + PhoneStepRecord(
            System.currentTimeMillis(),
            endTitle,
            old.progressSummary ?: endTitle,
            isError = phase == PhonePhase.FAILURE,
        )).takeLast(8)
        mutable.value = old.copy(phase = phase, terminal = true, paused = false, recentSteps = steps)
    }

    @Synchronized fun hide(token: Long?) { if (mutable.value?.token == token) { generation++; mutable.value = null; PhoneAgentStatus.setPaused(false) } }
    @Synchronized fun clear() { generation++; mutable.value = null; PhoneAgentStatus.setPaused(false) }
}

object PhoneAgentStatus {
    val store = PhoneStatusStore()
    val foreground = MutableStateFlow(false)

    private val mutablePaused = MutableStateFlow(false)
    val paused = mutablePaused.asStateFlow()

    @Volatile
    private var stopHandler: ((String) -> Unit)? = null

    private val interjections = ArrayDeque<String>()

    fun setPaused(value: Boolean) {
        mutablePaused.value = value
        store.setPausedFlag(value)
    }

    fun togglePaused(): Boolean {
        val next = !mutablePaused.value
        setPaused(next)
        return next
    }

    /** Suspends cleanly while the user has paused the floating control island. */
    suspend fun awaitIfPaused() {
        if (!mutablePaused.value) return
        mutablePaused.first { !it }
        delay(80)
    }

    fun registerStopHandler(handler: ((String) -> Unit)?) {
        stopHandler = handler
    }

    /** Immediately stops any active local phone task (or dismisses a preview). */
    fun requestStop(reason: String = "user_overlay_stop") {
        setPaused(false)
        val current = store.state.value
        if (current?.source == PhoneSource.PREVIEW) {
            store.finish(current.token, PhonePhase.CANCELLED)
            store.hide(current.token)
            return
        }
        val handler = stopHandler
        if (handler != null) {
            handler(reason)
        } else if (current != null && !current.terminal) {
            store.finish(current.token, PhonePhase.CANCELLED)
        }
    }

    /** Queues a live mid-task user instruction typed in the expanded floating island card. */
    @Synchronized
    fun enqueueInterjection(text: String) {
        val trimmed = text.trim().take(240)
        if (trimmed.isEmpty()) return
        if (interjections.size >= 4) interjections.removeFirst()
        interjections.addLast(trimmed)
        store.appendStep(store.state.value?.token, "插话指令", trimmed)
    }

    @Synchronized
    fun consumeInterjections(): List<String> {
        if (interjections.isEmpty()) return emptyList()
        val copy = interjections.toList()
        interjections.clear()
        return copy
    }

    @Synchronized
    fun clearInterjections() {
        interjections.clear()
    }

    fun visible(status: PhoneStatus?, appForeground: Boolean): Boolean =
        status != null && (!appForeground || status.source == PhoneSource.PREVIEW)
}

object PhoneConversationReturn {
    const val EXTRA = "phone_result_token"
    val requested = MutableStateFlow<String?>(null)
    private var pending: Pair<Long, String?>? = null
    @Synchronized fun prepare(status: PhoneStatus) { pending = status.token to status.sessionId }
    @Synchronized fun consume(token: Long): Boolean {
        val value = pending?.takeIf { it.first == token } ?: return false
        pending = null
        requested.value = value.second
        return true
    }
}

object PhoneOverlayValues {
    fun opacity(value: Float): Float = if (value.isFinite()) value.coerceIn(0.35f, 1f) else 0.85f
}
