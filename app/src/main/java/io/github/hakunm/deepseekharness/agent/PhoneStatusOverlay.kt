package io.github.hakunm.deepseekharness.agent

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.hakunm.deepseekharness.AppLocale
import io.github.hakunm.deepseekharness.MainActivity
import io.github.hakunm.deepseekharness.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PhoneOverlaySettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phone_status_overlay", Context.MODE_PRIVATE)
    val enabled get() = prefs.getBoolean("enabled", true)
    val edgeEnabled get() = prefs.getBoolean("edge_enabled", true)
    val lowMotion get() = prefs.getBoolean("low_motion", false)
    val opacity get() = PhoneOverlayValues.opacity(prefs.getFloat("opacity", 0.90f))
    val autoDismissEnabled get() = prefs.getBoolean("auto_dismiss_enabled", true)
    val autoReturnEnabled get() = prefs.getBoolean("auto_return_enabled", true)
    val autoCollapseEnabled get() = prefs.getBoolean("auto_collapse_enabled", false)
    val disclosureAccepted get() = prefs.getBoolean("disclosure_accepted", false)

    fun enable(value: Boolean) { prefs.edit().putBoolean("enabled", value).apply() }
    fun edgeEnable(value: Boolean) { prefs.edit().putBoolean("edge_enabled", value).apply() }
    fun lowMotion(value: Boolean) { prefs.edit().putBoolean("low_motion", value).apply() }
    fun opacity(value: Float) { prefs.edit().putFloat("opacity", PhoneOverlayValues.opacity(value)).apply() }
    fun autoDismissEnable(value: Boolean) { prefs.edit().putBoolean("auto_dismiss_enabled", value).apply() }
    fun autoReturnEnable(value: Boolean) { prefs.edit().putBoolean("auto_return_enabled", value).apply() }
    fun autoCollapseEnable(value: Boolean) { prefs.edit().putBoolean("auto_collapse_enabled", value).apply() }
    fun markDisclosureAccepted(value: Boolean = true) { prefs.edit().putBoolean("disclosure_accepted", value).apply() }
    fun listen(listener: SharedPreferences.OnSharedPreferenceChangeListener) = prefs.registerOnSharedPreferenceChangeListener(listener)
    fun unlisten(listener: SharedPreferences.OnSharedPreferenceChangeListener) = prefs.unregisterOnSharedPreferenceChangeListener(listener)
}

private enum class IslandForm { CAPSULE, CARD, BALL }

/**
 * Interactive 3-state Liquid Glass Floating Control Island owned exclusively by [PhoneControlService]
 * (`TYPE_ACCESSIBILITY_OVERLAY` — requires zero SYSTEM_ALERT_WINDOW permission):
 * - CAPSULE: top-center floating frosted pill (app icon, live phase + elapsed timer, Pause/Resume, Return)
 * - CARD: expanded step timeline + live interjection input + Fold-to-Ball + Immediate Stop
 * - BALL: compact 48dp edge-docked orb (tap to expand, long-press 1s to stop, auto-dim when idle)
 */
class PhoneStatusOverlay(private val service: PhoneControlService) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wm = service.getSystemService(WindowManager::class.java)
    private val settings = PhoneOverlaySettings(service)
    private val edge = PhoneEdgeOverlay(service)
    private val displayManager = service.getSystemService(android.hardware.display.DisplayManager::class.java)
    private val power = service.getSystemService(android.os.PowerManager::class.java)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private var previewJob: Job? = null
    private var tickJob: Job? = null
    private var idleDimJob: Job? = null
    private var autoFoldJob: Job? = null

    private var rootView: FrameLayout? = null
    private var currentForm: IslandForm = IslandForm.CAPSULE
    private var focusableForInput: Boolean = false
    private var ballDimmed: Boolean = false
    private var dockOnRight: Boolean = true
    private var customX: Int? = null
    private var customY: Int? = null

    private var closed = false
    private var current: PhoneStatus? = null
    private var captureMasked = false
    private var lastRenderedKey: String = ""

    private val displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) { render(forceRebuild = true) }
        override fun onDisplayChanged(id: Int) { render(forceRebuild = true) }
    }
    private val animatorObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { render() }
    }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        scope.launch { render(forceRebuild = true) }
    }

    fun maskForCapture(value: Boolean) {
        captureMasked = value
        render(forceRebuild = true)
    }

    private fun dp(value: Int): Int = (value * service.resources.displayMetrics.density).toInt()
    private fun dpf(value: Float): Float = value * service.resources.displayMetrics.density

    init {
        settings.listen(listener)
        displayManager.registerDisplayListener(displayListener, android.os.Handler(android.os.Looper.getMainLooper()))
        service.contentResolver.registerContentObserver(
            android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            animatorObserver,
        )
        scope.launch {
            PhoneAgentStatus.store.state.collectLatest { state ->
                val isNewTask = state?.token != current?.token
                current = state
                if (isNewTask) {
                    currentForm = IslandForm.CAPSULE
                    focusableForInput = false
                    ballDimmed = false
                    customX = null
                    customY = null
                }
                render(forceRebuild = true)
                if (state != null && (state.terminal || state.source == PhoneSource.PREVIEW)) {
                    delay(if (state.terminal) 9000L else 36000L)
                    PhoneAgentStatus.store.hide(state.token)
                }
            }
        }
        scope.launch { PhoneAgentStatus.foreground.collectLatest { render(forceRebuild = true) } }
        scope.launch { PhoneAgentStatus.paused.collectLatest { render(forceRebuild = true) } }
    }

    private fun screenMetrics(): Triple<Int, Int, Int> {
        var width = service.resources.displayMetrics.widthPixels
        var topInset = dp(32)
        var bottomInset = dp(24)
        if (Build.VERSION.SDK_INT >= 30) {
            val bounds = wm.currentWindowMetrics
            width = bounds.bounds.width()
            val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            val stable = bounds.windowInsets.getInsetsIgnoringVisibility(types)
            topInset = maxOf(stable.top, dp(24))
            bottomInset = maxOf(stable.bottom, dp(20))
        }
        return Triple(width, topInset, bottomInset)
    }

    private fun formatElapsed(startedAt: Long): String {
        val sec = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
    }

    private fun statusAccentColor(state: PhoneStatus): Int = when {
        state.paused -> Color.parseColor("#F59E0B")
        state.phase == PhonePhase.SUCCESS -> Color.parseColor("#22C55E")
        state.phase == PhonePhase.FAILURE -> Color.parseColor("#EF4444")
        state.phase == PhonePhase.CANCELLED -> Color.parseColor("#94A3B8")
        state.phase == PhonePhase.AWAITING_APPROVAL -> Color.parseColor("#F59E0B")
        state.phase == PhonePhase.EXECUTING -> Color.parseColor("#38BDF8")
        else -> Color.parseColor("#60A5FA")
    }

    private fun phaseTitleZh(state: PhoneStatus): String = when {
        state.paused -> "已暂停"
        state.source == PhoneSource.PREVIEW && !state.terminal -> "控制岛预览 · ${phaseShortZh(state.phase)}"
        state.phase == PhonePhase.EXECUTING -> phoneOverlayActionTitle(AppLocale.wrap(service), state.action)
        else -> phaseShortZh(state.phase)
    }

    private fun phaseShortZh(phase: PhonePhase): String = when (phase) {
        PhonePhase.OBSERVING -> "读取界面"
        PhonePhase.THINKING -> "规划步骤"
        PhonePhase.EXECUTING -> "执行操作"
        PhonePhase.AWAITING_APPROVAL -> "等待确认"
        PhonePhase.SUCCESS -> "任务完成"
        PhonePhase.FAILURE -> "执行异常"
        PhonePhase.CANCELLED -> "已停止"
    }

    private fun returnToApp(state: PhoneStatus) {
        PhoneConversationReturn.prepare(state)
        val intent = Intent(service, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(PhoneConversationReturn.EXTRA, state.token)
        runCatching { service.startActivity(intent) }
        if (state.terminal) PhoneAgentStatus.store.hide(state.token)
    }

    private fun scheduleIdleHelpers(state: PhoneStatus) {
        idleDimJob?.cancel()
        autoFoldJob?.cancel()
        if (currentForm == IslandForm.BALL && !state.paused && !state.terminal) {
            ballDimmed = false
            idleDimJob = scope.launch {
                delay(3000L)
                if (currentForm == IslandForm.BALL && !closed) {
                    ballDimmed = true
                    updateWindowAlphaAndLayout()
                }
            }
        } else {
            ballDimmed = false
        }
        if (settings.autoCollapseEnabled && !focusableForInput && !state.paused && !state.terminal) {
            if (currentForm == IslandForm.CARD) {
                autoFoldJob = scope.launch {
                    delay(7000L)
                    if (currentForm == IslandForm.CARD && !focusableForInput && !closed) {
                        currentForm = IslandForm.CAPSULE
                        render(forceRebuild = true)
                    }
                }
            } else if (currentForm == IslandForm.CAPSULE) {
                autoFoldJob = scope.launch {
                    delay(8000L)
                    if (currentForm == IslandForm.CAPSULE && !closed) {
                        currentForm = IslandForm.BALL
                        render(forceRebuild = true)
                    }
                }
            }
        }
    }

    private fun render(forceRebuild: Boolean = false) {
        if (closed) return
        val state = current.takeIf { !captureMasked && PhoneAgentStatus.visible(it, PhoneAgentStatus.foreground.value) }
        val displayOn = power.isInteractive &&
            displayManager.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.state == android.view.Display.STATE_ON
        val scale = android.provider.Settings.Global.getFloat(
            service.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        edge.render(state, settings.edgeEnabled && displayOn && currentForm != IslandForm.BALL, settings.lowMotion, scale, settings.opacity)
        if (!displayOn || !settings.enabled || state == null) {
            remove()
            return
        }

        // Keep key lightweight so we don't kill EditText focus during 1s timer ticks
        val key = "${state.token}|${currentForm.name}|${state.phase}|${state.action}|${state.paused}|${state.progressSummary}|${state.recentSteps.size}|${focusableForInput}"
        if (!forceRebuild && key == lastRenderedKey && rootView != null) {
            updateTimerTextOnly(state)
            return
        }
        lastRenderedKey = key

        val container = rootView ?: FrameLayout(service).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        if (!focusableForInput || forceRebuild) {
            container.removeAllViews()
            val contentView = when (currentForm) {
                IslandForm.CAPSULE -> buildCapsuleView(state)
                IslandForm.CARD -> buildCardView(state)
                IslandForm.BALL -> buildBallView(state)
            }
            container.addView(contentView)
        } else {
            updateTimerTextOnly(state)
        }

        val params = buildLayoutParams()
        try {
            if (rootView == null) {
                wm.addView(container, params)
                rootView = container
                startTimerLoop()
            } else {
                wm.updateViewLayout(container, params)
            }
            scheduleIdleHelpers(state)
        } catch (failure: RuntimeException) {
            phoneWindowOperation { throw failure }
            remove()
        }
    }

    private fun updateTimerTextOnly(state: PhoneStatus) {
        val root = rootView ?: return
        root.findViewWithTag<TextView>("island_timer")?.text = formatElapsed(state.startedAtMillis)
    }

    private fun updateWindowAlphaAndLayout() {
        val v = rootView ?: return
        runCatching { wm.updateViewLayout(v, buildLayoutParams()) }
    }

    private fun startTimerLoop() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive && rootView != null) {
                delay(1000L)
                current?.let { st ->
                    if (!st.terminal) updateTimerTextOnly(st)
                }
            }
        }
    }

    private fun buildLayoutParams(): WindowManager.LayoutParams {
        val (screenW, topInset, _) = screenMetrics()
        val maxPanelW = minOf(dp(356), (screenW - dp(24)).coerceAtLeast(dp(220)))
        val width = when (currentForm) {
            IslandForm.BALL -> dp(54)
            IslandForm.CAPSULE -> maxPanelW
            IslandForm.CARD -> maxPanelW
        }
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (focusableForInput) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)

        return WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            baseFlags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (currentForm == IslandForm.BALL) {
                gravity = Gravity.TOP or (if (dockOnRight) Gravity.END else Gravity.START)
                x = if (ballDimmed) -dp(14) else dp(8)
                y = customY ?: (topInset + dp(88))
                alpha = if (ballDimmed) (settings.opacity * 0.70f).coerceAtLeast(0.30f) else settings.opacity
            } else {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = customX ?: 0
                y = customY ?: (topInset + dp(8))
                alpha = settings.opacity
            }
            if (focusableForInput) {
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }
            title = "DSHarness Go Control Island"
        }
    }

    private fun createBrandIconView(state: PhoneStatus, sizeDp: Int): View {
        val box = FrameLayout(service).apply {
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(46, 255, 255, 255))
                setStroke(dp(1), Color.argb(72, 255, 255, 255))
            }
        }
        val iv = ImageView(service).apply {
            val pad = dp(5)
            setPadding(pad, pad, pad, pad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val appIcon = state.packageName?.takeIf { it != service.packageName }?.let { pkg ->
                runCatching { service.packageManager.getApplicationIcon(pkg) }.getOrNull()
            }
            if (appIcon != null) {
                setImageDrawable(appIcon)
            } else {
                setImageDrawable(ContextCompat.getDrawable(service, R.drawable.ic_go_brand))
                setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            }
        }
        box.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return box
    }

    private fun createCircleActionButton(
        label: String,
        bgColor: Int,
        textColor: Int = Color.WHITE,
        onClick: () -> Unit,
        onLongHoldStop: (() -> Unit)? = null,
    ): TextView = TextView(service).apply {
        text = label
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(bgColor)
            setStroke(dp(1), Color.argb(60, 255, 255, 255))
        }
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
        if (onLongHoldStop != null) {
            setOnLongClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongHoldStop()
                true
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTap(
        target: View,
        onTap: () -> Unit,
        onLongPress: (() -> Unit)? = null,
        snapToBallAtEdge: Boolean = false,
    ) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longTriggered = false
        var holdJob: Job? = null

        target.setOnTouchListener { v, event ->
            val (screenW, topInset, _) = screenMetrics()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    val lp = rootView?.layoutParams as? WindowManager.LayoutParams
                    startX = lp?.x ?: 0
                    startY = lp?.y ?: (topInset + dp(8))
                    moved = false
                    longTriggered = false
                    if (ballDimmed) {
                        ballDimmed = false
                        updateWindowAlphaAndLayout()
                    }
                    if (onLongPress != null) {
                        holdJob?.cancel()
                        holdJob = scope.launch {
                            delay(950L)
                            if (!moved && !closed) {
                                longTriggered = true
                                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                onLongPress()
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                        holdJob?.cancel()
                        if (currentForm == IslandForm.BALL) {
                            customY = (startY + dy).coerceIn(topInset + dp(8), service.resources.displayMetrics.heightPixels - dp(120))
                            dockOnRight = event.rawX >= screenW / 2f
                        } else {
                            customX = (startX + dx).coerceIn(-screenW / 3, screenW / 3)
                            customY = (startY + dy).coerceIn(topInset + dp(4), service.resources.displayMetrics.heightPixels - dp(160))
                        }
                        updateWindowAlphaAndLayout()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    holdJob?.cancel()
                    if (!moved && !longTriggered) {
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onTap()
                    } else if (moved && snapToBallAtEdge &&
                        (event.rawX < dp(54) || event.rawX > screenW - dp(54))
                    ) {
                        dockOnRight = event.rawX >= screenW / 2f
                        currentForm = IslandForm.BALL
                        render(forceRebuild = true)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun buildCapsuleHeaderRow(state: PhoneStatus, expanded: Boolean): LinearLayout {
        val accent = statusAccentColor(state)
        return LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))

            // Left: App / Brand icon (tap folds to Ball!)
            val iconBadge = createBrandIconView(state, 34).apply {
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    focusableForInput = false
                    currentForm = IslandForm.BALL
                    render(forceRebuild = true)
                }
            }
            addView(iconBadge)

            // Middle: Live phase + timer + step summary (tap toggles Card / Capsule, drag repositions)
            val middle = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                    marginEnd = dp(8)
                }

                val topLine = LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val dot = View(service).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(accent)
                    }
                }
                val titleView = TextView(service).apply {
                    text = phaseTitleZh(state)
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val timerView = TextView(service).apply {
                    tag = "island_timer"
                    text = formatElapsed(state.startedAtMillis)
                    setTextColor(Color.argb(190, 226, 232, 240))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.MONOSPACE
                }
                topLine.addView(dot)
                topLine.addView(titleView)
                topLine.addView(timerView)

                val summaryText = PhoneProgress.safe(state.progressSummary)
                    ?: if (state.terminal) "点右侧返回 DSHarness Go 查看结果" else "正在协同执行手机任务…"
                val subView = TextView(service).apply {
                    text = if (expanded) "$summaryText · 点此收起" else "$summaryText · 点此展开"
                    setTextColor(Color.argb(200, 203, 213, 225))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                addView(topLine)
                addView(subView)
            }
            attachDragAndTap(
                target = middle,
                onTap = {
                    focusableForInput = false
                    currentForm = if (expanded) IslandForm.CAPSULE else IslandForm.CARD
                    render(forceRebuild = true)
                },
                snapToBallAtEdge = !expanded,
            )
            addView(middle)

            // Right buttons: Pause/Resume (hold 1s to stop!) + Return to DSHarness Go
            if (!state.terminal) {
                val pauseBtn = createCircleActionButton(
                    label = if (state.paused) "▶" else "⏸",
                    bgColor = if (state.paused) Color.argb(215, 245, 158, 11) else Color.argb(46, 255, 255, 255),
                    onClick = { PhoneAgentStatus.togglePaused() },
                    onLongHoldStop = { PhoneAgentStatus.requestStop("capsule_long_press_stop") },
                ).apply {
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(6)
                }
                addView(pauseBtn)
            }
            val returnBtn = createCircleActionButton(
                label = "↗",
                bgColor = Color.argb(72, 56, 189, 248),
                onClick = { returnToApp(state) },
            )
            addView(returnBtn)
        }
    }

    private fun buildCapsuleView(state: PhoneStatus): View {
        val accent = statusAccentColor(state)
        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(226, 16, 21, 32))
                cornerRadius = dpf(28f)
                setStroke(dp(1), Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
            elevation = dpf(10f)
            addView(buildCapsuleHeaderRow(state, expanded = false))
        }
    }

    private fun buildCardView(state: PhoneStatus): View {
        val accent = statusAccentColor(state)
        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(236, 15, 20, 31))
                cornerRadius = dpf(24f)
                setStroke(dp(1), Color.argb(115, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
            elevation = dpf(14f)

            addView(buildCapsuleHeaderRow(state, expanded = true))

            // Subtle glass divider
            addView(View(service).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                setBackgroundColor(Color.argb(30, 255, 255, 255))
            })

            // Recent steps timeline (scrollable up to 148dp)
            val stepsScroll = ScrollView(service).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(4)
                }
            }
            val stepsCol = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(4), dp(14), dp(6))
            }
            val modeLabel = when (state.observationMode) {
                PhoneObservationMode.ACCESSIBILITY -> "无障碍语义"
                PhoneObservationMode.VISUAL -> "视觉无感截屏"
                PhoneObservationMode.HYBRID -> "语义 + 视觉混合"
            }
            stepsCol.addView(TextView(service).apply {
                text = "当前模式：$modeLabel · 长按暂停键或点下方按钮可急停"
                setTextColor(Color.argb(170, 148, 163, 184))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, 0, 0, dp(6))
            })

            val steps = state.recentSteps.takeLast(5)
            if (steps.isEmpty()) {
                stepsCol.addView(TextView(service).apply {
                    text = "等待下一步操作…"
                    setTextColor(Color.argb(180, 203, 213, 225))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                })
            } else {
                steps.forEach { step ->
                    val row = LinearLayout(service).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
                    }
                    row.addView(View(service).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(8) }
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(if (step.isError) Color.parseColor("#EF4444") else Color.parseColor("#38BDF8"))
                        }
                    })
                    row.addView(TextView(service).apply {
                        text = "${step.title} · ${step.detail}"
                        setTextColor(Color.argb(230, 241, 245, 249))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    row.addView(TextView(service).apply {
                        text = timeFmt.format(Date(step.timestampMillis))
                        setTextColor(Color.argb(140, 148, 163, 184))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.MONOSPACE
                        setPadding(dp(6), 0, 0, 0)
                    })
                    stepsCol.addView(row)
                }
            }
            stepsScroll.addView(stepsCol)
            addView(stepsScroll)

            // Mid-task interjection input bar (only while active!)
            if (!state.terminal) {
                val inputRow = LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(4), dp(12), dp(8))
                }
                val edit = EditText(service).apply {
                    hint = "中途插话改方向（点此输入）…"
                    setHintTextColor(Color.argb(140, 203, 213, 225))
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    isSingleLine = true
                    imeOptions = EditorInfo.IME_ACTION_SEND
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = GradientDrawable().apply {
                        setColor(Color.argb(38, 255, 255, 255))
                        cornerRadius = dpf(16f)
                        setStroke(dp(1), Color.argb(55, 255, 255, 255))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                    setOnClickListener {
                        if (!focusableForInput) {
                            focusableForInput = true
                            updateWindowAlphaAndLayout()
                            post {
                                requestFocus()
                                service.getSystemService(InputMethodManager::class.java)
                                    ?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                            }
                        }
                    }
                }
                val submitInterjection = {
                    val txt = edit.text?.toString()?.trim().orEmpty()
                    if (txt.isNotEmpty()) {
                        PhoneAgentStatus.enqueueInterjection(txt)
                        edit.setText("")
                    }
                    focusableForInput = false
                    service.getSystemService(InputMethodManager::class.java)
                        ?.hideSoftInputFromWindow(edit.windowToken, 0)
                    render(forceRebuild = true)
                }
                edit.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                        submitInterjection()
                        true
                    } else false
                }
                val sendBtn = TextView(service).apply {
                    text = "发送"
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#2563EB"))
                        cornerRadius = dpf(16f)
                    }
                    setOnClickListener { submitInterjection() }
                }
                inputRow.addView(edit)
                inputRow.addView(sendBtn)
                addView(inputRow)
            }

            // Bottom action bar: Fold to Ball + Immediate Stop (or Close)
            val footer = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(4), dp(12), dp(12))
            }
            val foldBtn = TextView(service).apply {
                text = "收成小球"
                setTextColor(Color.argb(230, 226, 232, 240))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = GradientDrawable().apply {
                    setColor(Color.argb(38, 255, 255, 255))
                    cornerRadius = dpf(16f)
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    focusableForInput = false
                    currentForm = IslandForm.BALL
                    render(forceRebuild = true)
                }
            }
            val stopBtn = TextView(service).apply {
                text = if (state.terminal) "关闭控制岛" else "立即停止"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = GradientDrawable().apply {
                    setColor(if (state.terminal) Color.parseColor("#334155") else Color.parseColor("#DC2626"))
                    cornerRadius = dpf(16f)
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    focusableForInput = false
                    if (state.terminal) {
                        PhoneAgentStatus.store.hide(state.token)
                    } else {
                        PhoneAgentStatus.requestStop("card_stop_button")
                    }
                }
            }
            footer.addView(foldBtn)
            footer.addView(stopBtn)
            addView(footer)
        }
    }

    private fun buildBallView(state: PhoneStatus): View {
        val accent = statusAccentColor(state)
        val orb = FrameLayout(service).apply {
            layoutParams = FrameLayout.LayoutParams(dp(50), dp(50))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(232, 16, 22, 34))
                setStroke(dp(2), accent)
            }
            elevation = dpf(10f)
        }
        val iv = ImageView(service).apply {
            val pad = dp(10)
            setPadding(pad, pad, pad, pad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(ContextCompat.getDrawable(service, R.drawable.ic_go_brand))
            setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        }
        orb.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        attachDragAndTap(
            target = orb,
            onTap = {
                currentForm = IslandForm.CAPSULE
                render(forceRebuild = true)
            },
            onLongPress = {
                PhoneAgentStatus.requestStop("ball_long_press_stop")
            },
            snapToBallAtEdge = false,
        )
        return orb
    }

    private fun remove() {
        tickJob?.cancel(); tickJob = null
        idleDimJob?.cancel(); idleDimJob = null
        autoFoldJob?.cancel(); autoFoldJob = null
        focusableForInput = false
        lastRenderedKey = ""
        rootView?.let { phoneWindowOperation { wm.removeViewImmediate(it) } }
        rootView = null
    }

    /** Service-owned interactive preview of the 3-state Liquid Glass Control Island. */
    fun preview(): Boolean {
        val session = service.getSharedPreferences("pocket_local_mode", Context.MODE_PRIVATE).getString("current_session", null)
        val token = PhoneAgentStatus.store.preview(session) ?: return false
        previewJob?.cancel()
        val localized = AppLocale.wrap(service)
        val examples = localized.resources.getStringArray(R.array.phone_overlay_progress_examples)
        PhoneAgentStatus.store.update(token, PhonePhase.OBSERVING, PhoneStatusAction.OBSERVE, progressSummary = examples[0])
        previewJob = scope.launch {
            val phases = listOf(
                PhonePhase.THINKING to 1,
                PhonePhase.EXECUTING to 2,
                PhonePhase.OBSERVING to 0,
                PhonePhase.AWAITING_APPROVAL to 3,
            )
            for ((phase, idx) in phases) {
                delay(4500L)
                if (PhoneAgentStatus.store.state.value?.token != token) return@launch
                if (!PhoneAgentStatus.paused.value) {
                    PhoneAgentStatus.store.update(
                        token,
                        phase,
                        if (phase == PhonePhase.EXECUTING) PhoneStatusAction.CLICK else PhoneStatusAction.OBSERVE,
                        progressSummary = examples.getOrElse(idx) { "模拟手机控制执行中…" },
                    )
                }
            }
            delay(6000L)
            if (PhoneAgentStatus.store.state.value?.token == token) {
                PhoneAgentStatus.store.finish(token, PhonePhase.SUCCESS)
            }
        }
        return true
    }

    fun close() {
        closed = true
        previewJob?.cancel()
        displayManager.unregisterDisplayListener(displayListener)
        service.contentResolver.unregisterContentObserver(animatorObserver)
        edge.remove()
        settings.unlisten(listener)
        scope.cancel()
        remove()
        PhoneAgentStatus.store.clear()
    }
}
