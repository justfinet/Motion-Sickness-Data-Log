package com.carsick.recorder.scheduling

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.carsick.recorder.receiver.AlarmReceiver

/**
 * 闹钟调度模块：基于 [AlarmManager] 在精确的理论时间点触发提醒。
 *
 * 设计要点：
 * - 所有理论提醒时间由 [com.carsick.recorder.core.TimeCalculator] 基于 baseTime 计算，
 *   这里只负责"在指定时间戳触发"。即使某次闹钟因 Doze/后台限制延迟触发，
 *   下一次仍由 baseTime 重新推导，时间轴不会漂移。
 * - 理论节点闹钟使用 [AlarmManager.setAlarmClock]——系统优先级最高，被视为"用户设置的闹钟"，
 *   Doze 模式下也会准时触发，且不受 1 次/9 分钟配额限制，国产 ROM 上最可靠。
 * - 到点后的响铃由 [AlarmReceiver] 触发，通过独立协程自持 WakeLock 在指定时长后停止，
 *   不再排定额外闹钟（铃声循环播放，由 [com.carsick.recorder.data.RecordRepository] 控制停止时机）。
 */
class ReminderScheduler(private val context: Context) {

    private val alarmManager: AlarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** 是否拥有精确闹钟权限（Android 12+）。保留供权限检查展示。 */
    fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else true
    }

    /**
     * 排定下一次理论节点闹钟。同一时刻只存在一个理论闹钟（重复排期会覆盖旧的）。
     * 使用 setAlarmClock：最高优先级，Doze 下准时触发，不受配额限制。
     */
    fun scheduleTheoretical(triggerAtMs: Long, sessionStart: Long) {
        val pi = theoreticalPendingIntent(sessionStart)
        val now = System.currentTimeMillis()
        val trigger = if (triggerAtMs < now) now else triggerAtMs
        // setAlarmClock 无需精确闹钟权限，也不会抛 SecurityException。
        val info = AlarmManager.AlarmClockInfo(trigger, null)
        alarmManager.setAlarmClock(info, pi)
    }

    fun cancelTheoretical(sessionStart: Long) {
        alarmManager.cancel(theoreticalPendingIntent(sessionStart))
    }

    fun cancelAll(sessionStart: Long) {
        cancelTheoretical(sessionStart)
    }

    private fun theoreticalPendingIntent(sessionStart: Long): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_THEORETICAL
            putExtra(AlarmReceiver.EXTRA_SESSION_START, sessionStart)
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_THEORETICAL,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        private const val REQUEST_THEORETICAL = 1001
    }
}
