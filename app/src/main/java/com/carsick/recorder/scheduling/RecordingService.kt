package com.carsick.recorder.scheduling

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.carsick.recorder.core.TimeCalculator
import com.carsick.recorder.notification.NotificationHelper

/**
 * 记录期间的前台服务。
 *
 * 目的：在记录进行中提升进程优先级，降低系统在后台/锁屏时回收 App 进程的概率，
 * 从而让 [ReminderScheduler] 排定的闹钟更可靠地由本进程接收处理。
 *
 * 注意：本服务不负责计时（计时由 [AlarmManager] + 时间重算完成），
 * 即使本服务被系统杀死，闹钟 BroadcastReceiver 仍可独立唤醒并恢复状态。
 *
 * 常驻通知会每秒更新"距离下一次询问"的倒计时，方便用户在通知栏直接看到下一次提醒还剩多久。
 */
class RecordingService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var baseTime: Long = 0L
    private var intervalMs: Long = 5L * 60_000L
    private var intervalMin: Int = 5
    private lateinit var notifier: NotificationHelper
    private lateinit var nm: NotificationManager

    private val updateRunnable = object : Runnable {
        override fun run() {
            updateNotification()
            // 每秒刷新一次倒计时。
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        notifier = NotificationHelper(this)
        nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 新 intent 带参数则更新；START_STICKY 重建时 intent 为 null，沿用已有值。
        intent?.getLongExtra(EXTRA_BASE_TIME, 0L)?.takeIf { it > 0 }?.let { baseTime = it }
        intent?.getIntExtra(EXTRA_INTERVAL_MIN, 5)?.let { intervalMin = it }
        intervalMs = intervalMin.toLong() * 60_000L

        startForegroundWithCurrent()

        // 启动每秒刷新（先取消旧的避免重复）。
        handler.removeCallbacks(updateRunnable)
        handler.post(updateRunnable)

        // START_STICKY：进程被杀后系统会尝试重建本服务（intent 可能为 null），
        // 由 [BootReceiver]/闹钟触发时重新带上真实数据启动覆盖即可。
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(updateRunnable)
        super.onDestroy()
    }

    private fun startForegroundWithCurrent() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NotificationHelper.NOTIF_ID_SERVICE,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NotificationHelper.NOTIF_ID_SERVICE, notification)
        }
    }

    /** 用当前 baseTime/interval 计算倒计时并构建通知。 */
    private fun buildNotification(): android.app.Notification {
        val baseTimeStr = if (baseTime > 0) TimeCalculator.formatHm(baseTime) else "--:--"
        val now = System.currentTimeMillis()
        val countdownMs = if (baseTime > 0)
            TimeCalculator.distanceToNext(baseTime, intervalMs, now) else 0L
        val countdownText = if (baseTime > 0)
            TimeCalculator.formatCountdown(countdownMs) else "--:--"
        return notifier.buildServiceNotification(baseTimeStr, intervalMin, countdownText)
    }

    /** 仅更新通知内容（不重新走 startForeground，避免某些 ROM 的副作用）。 */
    private fun updateNotification() {
        if (baseTime <= 0) return
        nm.notify(NotificationHelper.NOTIF_ID_SERVICE, buildNotification())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_BASE_TIME = "base_time"
        const val EXTRA_INTERVAL_MIN = "interval_min"

        const val ACTION_START = "com.carsick.recorder.action.START_RECORDING"
        const val ACTION_STOP = "com.carsick.recorder.action.STOP_RECORDING"
    }
}
