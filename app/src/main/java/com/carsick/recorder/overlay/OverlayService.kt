package com.carsick.recorder.overlay

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import com.carsick.recorder.appContainer
import com.carsick.recorder.core.TimeCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 环形倒计时悬浮窗服务。
 *
 * 行为：
 * - 在屏幕上层显示一个可拖动的环形进度 View，实时展示"距离下一次询问"的倒计时。
 * - 环的填充比例 = 当前周期已过时间 / 间隔；环满即代表倒计时到。
 * - 透明度由设置 [com.carsick.recorder.data.Settings.overlayAlpha] 实时驱动。
 * - 单击悬浮窗关闭自身（再由 App 重新开启）。
 *
 * 权限：需 [Settings.canDrawOverlays]（系统"显示在其他应用上层"权限），
 * 由调用方在启动前检查；若无权限则 startService 不会添加 View。
 */
class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var overlayView: OverlayView
    private lateinit var params: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var baseTime: Long = 0L
    private var intervalMs: Long = 5L * 60_000L
    private var attached = false

    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = OverlayView(this)

        val size = dp(96)
        params = WindowManager.LayoutParams(
            size, size,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = dp(120)
        }
        setupTouch()

        // 实时订阅透明度设置。
        scope.launch {
            appContainer.prefs.settings.collectLatest { s ->
                overlayView.overlayAlpha = s.overlayAlpha
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getLongExtra(EXTRA_BASE_TIME, 0L)?.takeIf { it > 0 }?.let { baseTime = it }
        intent?.getLongExtra(EXTRA_INTERVAL_MS, 0L)?.takeIf { it > 0 }?.let { intervalMs = it }

        if (!attached && Settings.canDrawOverlays(this)) {
            try {
                wm.addView(overlayView, params)
                attached = true
                handler.post(ticker)
            } catch (_: Throwable) {
                // 无权限或 ROM 拒绝，静默失败。
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        if (attached) {
            try { wm.removeView(overlayView) } catch (_: Throwable) {}
            attached = false
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateProgress() {
        if (baseTime <= 0 || intervalMs <= 0) return
        val now = System.currentTimeMillis()
        val dist = TimeCalculator.distanceToNext(baseTime, intervalMs, now)
        val elapsedInCycle = (intervalMs - dist).coerceIn(0L, intervalMs)
        overlayView.progress = elapsedInCycle.toFloat() / intervalMs.toFloat()
        overlayView.centerText = TimeCalculator.formatCountdown(dist)
    }

    /**
     * 触摸：拖动移动位置；短按（未移动且 <300ms）关闭悬浮窗。
     */
    private fun setupTouch() {
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        var startX = 0
        var startY = 0
        var moved = false
        overlayView.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    downTime = System.currentTimeMillis()
                    startX = params.x; startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    params.x = startX + dx.toInt()
                    params.y = startY + dy.toInt()
                    try { wm.updateViewLayout(overlayView, params) } catch (_: Throwable) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && System.currentTimeMillis() - downTime < 300) {
                        stopSelf()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        const val EXTRA_BASE_TIME = "base_time"
        const val EXTRA_INTERVAL_MS = "interval_ms"
    }
}
