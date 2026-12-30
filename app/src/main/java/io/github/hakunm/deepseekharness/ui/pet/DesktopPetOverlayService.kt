package io.github.hakunm.deepseekharness.ui.pet

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import io.github.hakunm.deepseekharness.MainActivity
import io.github.hakunm.deepseekharness.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * System-wide floating desktop pet overlay ("App 外显示") modeled on
 * ccch1mneyyy/dsh-go's `PetOverlayService.kt` + `PetView.kt`.
 * Lets Deepy 小鲸鱼 or 鲸娘 follow the user onto the Android home screen & other apps.
 */
class DesktopPetOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var overlayView: FloatingPetCanvasView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentPackId: String = "deepy-whale"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopOverlay()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STATE -> {
                val stateName = intent.getStringExtra(EXTRA_STATE)
                val st = runCatching { DshPetVisualState.valueOf(stateName.orEmpty()) }
                    .getOrDefault(DshPetVisualState.IDLE)
                overlayView?.setVisualState(st)
                return START_NOT_STICKY
            }
        }
        val packId = intent?.getStringExtra(EXTRA_PACK_ID)?.takeIf { it.isNotBlank() } ?: currentPackId
        currentPackId = packId
        if (!Settings.canDrawOverlays(this)) {
            _activePackId.value = null
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundSafe()
        showOverlay(packId)
        _activePackId.value = packId
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopOverlay()
        _activePackId.value = null
        super.onDestroy()
    }

    private fun startForegroundSafe() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "桌面桌宠悬浮窗", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            },
        )
        val openIntent = PendingIntent.getActivity(
            this,
            NOTIF_ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            NOTIF_ID + 1,
            Intent(this, DesktopPetOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("DSHarness Go 桌宠陪伴中")
            .setContentText("点按返回应用，或在此关闭桌面悬浮显示")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "收起桌宠", stopIntent).build())
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        }
    }

    private fun showOverlay(packId: String) {
        val wm = getSystemService(WindowManager::class.java) ?: return
        windowManager = wm
        if (overlayView != null) {
            overlayView?.setPack(packId)
            return
        }
        val dm = resources.displayMetrics
        val sizePx = (92f * dm.density).roundToInt()
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - sizePx - (14f * dm.density).roundToInt()
            y = (dm.heightPixels * 0.58f).roundToInt()
        }
        val view = FloatingPetCanvasView(this, packId) { dx, dy, action ->
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    params.x = (params.x + dx).coerceIn(0, dm.widthPixels - sizePx)
                    params.y = (params.y + dy).coerceIn((40 * dm.density).roundToInt(), dm.heightPixels - sizePx)
                    runCatching { wm.updateViewLayout(overlayView, params) }
                }
                MotionEvent.ACTION_UP -> {
                    // Edge-snap softly to left or right border just like dsh-go EdgeSnap.kt
                    val margin = (10f * dm.density).roundToInt()
                    params.x = if (params.x + sizePx / 2 < dm.widthPixels / 2) margin else dm.widthPixels - sizePx - margin
                    runCatching { wm.updateViewLayout(overlayView, params) }
                }
            }
        }
        layoutParams = params
        overlayView = view
        runCatching { wm.addView(view, params) }
    }

    private fun stopOverlay() {
        val v = overlayView ?: return
        overlayView = null
        v.stopAnimation()
        runCatching { windowManager?.removeView(v) }
    }

    private inner class FloatingPetCanvasView(
        context: Context,
        initialPackId: String,
        private val onDrag: (dx: Int, dy: Int, action: Int) -> Unit,
    ) : View(context) {
        private val appContext = context.applicationContext
        private val handler = Handler(Looper.getMainLooper())
        private val loaderExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "dsh-pet-sheet-loader").apply { isDaemon = true }
        }
        private val paint = Paint().apply { isFilterBitmap = false }
        private var packId = initialPackId
        private var pack: DshPetPackSpec? = DshPetPackCache.loadSpec(appContext, initialPackId)
        private var state = DshPetVisualState.IDLE
        private var frameIdx = 0
        @Volatile private var cachedSheetKey: String? = null
        @Volatile private var cachedSheetBitmap: android.graphics.Bitmap? = null
        @Volatile private var loadingSheetKey: String? = null
        private var lastRawX = 0f
        private var lastRawY = 0f
        private var downRawX = 0f
        private var downRawY = 0f
        private var dragging = false
        private var lastTapMs = 0L

        private val ticker = object : Runnable {
            override fun run() {
                val anim = pack?.resolveAnim(state)
                if (anim != null && anim.frames.isNotEmpty()) {
                    frameIdx = (frameIdx + 1) % anim.frames.size
                    invalidate()
                    val delayMs = anim.frames[frameIdx].ms.toLong().coerceAtLeast(40L)
                    handler.postDelayed(this, delayMs)
                } else {
                    handler.postDelayed(this, 180L)
                }
            }
        }

        init {
            requestCurrentSheetAsync()
            handler.post(ticker)
        }

        private fun requestCurrentSheetAsync() {
            val anim = pack?.resolveAnim(state) ?: return
            val targetPackId = packId
            val sheetName = anim.sheet
            val key = "$targetPackId::$sheetName"
            if (cachedSheetKey == key && cachedSheetBitmap != null) return
            if (loadingSheetKey == key) return
            loadingSheetKey = key
            runCatching {
                loaderExecutor.execute {
                    val bmp = DshPetPackCache.loadSheet(appContext, targetPackId, sheetName)
                    if (loadingSheetKey == key) {
                        cachedSheetKey = key
                        cachedSheetBitmap = bmp
                        loadingSheetKey = null
                        postInvalidate()
                    }
                }
            }
        }

        fun setPack(id: String) {
            packId = id
            pack = DshPetPackCache.loadSpec(appContext, id)
            cachedSheetKey = null
            cachedSheetBitmap = null
            loadingSheetKey = null
            frameIdx = 0
            requestCurrentSheetAsync()
            invalidate()
        }

        fun setVisualState(next: DshPetVisualState) {
            if (state == next) return
            state = next
            frameIdx = 0
            requestCurrentSheetAsync()
            invalidate()
        }

        fun stopAnimation() {
            handler.removeCallbacksAndMessages(null)
            loadingSheetKey = null
            loaderExecutor.shutdownNow()
        }

        override fun onDetachedFromWindow() {
            stopAnimation()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val spec = pack ?: return
            val anim = spec.resolveAnim(state) ?: return
            val expectedKey = "$packId::${anim.sheet}"
            if (cachedSheetKey != expectedKey) {
                requestCurrentSheetAsync()
            }
            val bmp = cachedSheetBitmap?.takeIf { !it.isRecycled } ?: return
            if (anim.frames.isEmpty()) return
            val cell = anim.frames[frameIdx % anim.frames.size].index
            val col = cell % anim.cols
            val row = cell / anim.cols
            val src = Rect(col * anim.frameW, row * anim.frameH, (col + 1) * anim.frameW, (row + 1) * anim.frameH)
            val scale = minOf(width / spec.canvasW, height / spec.canvasH)
            val ox = (width - spec.canvasW * scale) / 2f
            val oy = (height - spec.canvasH * scale) / 2f
            val dst = Rect(
                (ox + anim.box.x * scale).roundToInt(),
                (oy + anim.box.y * scale).roundToInt(),
                (ox + (anim.box.x + anim.box.w) * scale).roundToInt(),
                (oy + (anim.box.y + anim.box.h) * scale).roundToInt(),
            )
            paint.isFilterBitmap = !spec.pixelArt
            canvas.drawBitmap(bmp, src, dst, paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - lastRawX).roundToInt()
                    val dy = (event.rawY - lastRawY).roundToInt()
                    if (!dragging && (abs(event.rawX - downRawX) > 10f || abs(event.rawY - downRawY) > 10f)) {
                        dragging = true
                        setVisualState(DshPetVisualState.DRAGGING)
                    }
                    if (dragging) {
                        onDrag(dx, dy, MotionEvent.ACTION_MOVE)
                    }
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        setVisualState(DshPetVisualState.IDLE)
                        onDrag(0, 0, MotionEvent.ACTION_UP)
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastTapMs < 360L) {
                            // Double-tap brings user right back into DSHarness Go
                            runCatching {
                                startActivity(
                                    Intent(context, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                )
                            }
                        } else {
                            setVisualState(DshPetVisualState.REACTING)
                            handler.postDelayed({
                                if (!dragging && state == DshPetVisualState.REACTING) setVisualState(DshPetVisualState.IDLE)
                            }, 1800L)
                        }
                        lastTapMs = now
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    companion object {
        private const val CHANNEL_ID = "dsh-desktop-pet"
        private const val NOTIF_ID = 3091
        private const val ACTION_STOP = "io.github.hakunm.deepseekharness.PET_OVERLAY_STOP"
        private const val ACTION_STATE = "io.github.hakunm.deepseekharness.PET_OVERLAY_STATE"
        private const val EXTRA_PACK_ID = "pack_id"
        private const val EXTRA_STATE = "visual_state"

        private val _activePackId = MutableStateFlow<String?>(null)
        val activePackId: StateFlow<String?> = _activePackId.asStateFlow()

        fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

        fun openOverlayPermissionSettings(context: Context) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }

        fun start(context: Context, packId: String) {
            if (!canDrawOverlays(context)) {
                openOverlayPermissionSettings(context)
                return
            }
            val intent = Intent(context, DesktopPetOverlayService::class.java).putExtra(EXTRA_PACK_ID, packId)
            runCatching { context.startForegroundService(intent) }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, DesktopPetOverlayService::class.java).setAction(ACTION_STOP))
            }
        }

        fun pushState(context: Context, state: DshPetVisualState) {
            if (_activePackId.value == null) return
            runCatching {
                context.startService(
                    Intent(context, DesktopPetOverlayService::class.java)
                        .setAction(ACTION_STATE)
                        .putExtra(EXTRA_STATE, state.name),
                )
            }
        }
    }
}
