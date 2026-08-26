package com.carsick.recorder.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carsick.recorder.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 闹钟触发接收器。
 *
 * 处理理论节点到期闹钟（见 [com.carsick.recorder.scheduling.ReminderScheduler]）：
 * - [ACTION_THEORETICAL]：理论节点到期 → 调用 [recomputeAndSync]
 *   （补建记录 + 自动确认 + 发送 1 条通知并开始循环响铃 + 排下一次闹钟）。
 * - 若有到期提醒（返回 true），则调用 [ringForDuration] 在**独立协程**中
 *   响铃指定时长后停止；响铃独立协程自持 WakeLock，不占用本广播的 goAsync 窗口。
 *
 * 可靠性加固：
 * 1. **异常兜底重排**：若 [recomputeAndSync] 抛异常（DB/通知错误），下一次闹钟将不会被
 *    排定，导致后续提醒彻底中断。catch 块调用 [scheduleFallbackNextAlarm] 保证
 *    提醒链路不因单次失败而断裂。
 * 2. **进程优先级恢复**：每次闹钟触发后若仍在记录中，重新拉起前台服务，对抗国产 ROM
 *    后台清理，确保响铃期间进程存活。
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_THEORETICAL) return
        val pending = goAsync()

        scope.launch {
            try {
                val repo = context.appContainer.repository
                // recomputeAndSync 发送提醒通知并开始循环响铃；返回 true 表示本周期有提醒。
                if (repo.recomputeAndSync(System.currentTimeMillis())) {
                    // 响铃指定时长后停止（独立协程 + 自持 WakeLock，不阻塞 goAsync）。
                    repo.ringForDuration()
                }
                // 触发后确保前台服务在运行（对抗进程被杀）。
                repo.ensureServiceAliveIfRecording()
            } catch (t: Throwable) {
                // 兜底：重算失败时下一次闹钟不会被排定，此处补排，避免提醒彻底中断。
                runCatching { context.appContainer.repository.scheduleFallbackNextAlarm() }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        const val ACTION_THEORETICAL = "com.carsick.recorder.action.THEORETICAL"
        const val EXTRA_SESSION_START = "session_start"
    }
}