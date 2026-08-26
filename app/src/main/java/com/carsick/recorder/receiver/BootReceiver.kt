package com.carsick.recorder.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carsick.recorder.appContainer
import com.carsick.recorder.data.RecordStatus
import com.carsick.recorder.overlay.OverlayService
import com.carsick.recorder.scheduling.RecordingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 开机/应用更新后恢复接收器。
 *
 * AlarmManager 排定的闹钟在手机重启后会被清空，因此需在开机完成后，
 * 读取持久化状态：若仍处于 RECORDING 状态，则重新启动前台服务并调用
 * [com.carsick.recorder.data.RecordRepository.recomputeAndSync] 重排闹钟、
 * 补发错过的提醒。时间轴由 baseTime 重新推导，绝不漂移。
 *
 * 可靠性加固（与 [AlarmReceiver] 对齐）：
 * 1. **补发提醒**：若开机恢复时刚好有节点到期（距今不超过一个间隔），[recomputeAndSync]
 *    返回 true，这里同样调用 [ringForDuration] 响铃指定时长，与闹钟触发行为一致。
 * 2. **异常兜底重排**：recompute 失败时调用 [scheduleFallbackNextAlarm] 保证提醒不断。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val pending = goAsync()
        scope.launch {
            try {
                val repo = context.appContainer.repository
                val state = repo.recordState.first()
                if (state.status == RecordStatus.RECORDING) {
                    // 重启前台服务（提升存活率）。
                    val svcIntent = Intent(context, RecordingService::class.java).apply {
                        this.action = RecordingService.ACTION_START
                        putExtra(RecordingService.EXTRA_BASE_TIME, state.baseTime)
                        putExtra(RecordingService.EXTRA_INTERVAL_MIN, (state.intervalMs / 60_000L).toInt())
                    }
                    try {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                            context.startForegroundService(svcIntent)
                        } else {
                            context.startService(svcIntent)
                        }
                    } catch (_: Throwable) {
                        // 后台启动前台服务受限时忽略；闹钟重排仍能保证提醒。
                    }
                    // 恢复悬浮窗（若已授权）。
                    runCatching {
                        val oIntent = Intent(context, OverlayService::class.java).apply {
                            putExtra(OverlayService.EXTRA_BASE_TIME, state.baseTime)
                            putExtra(OverlayService.EXTRA_INTERVAL_MS, state.intervalMs)
                        }
                        context.startService(oIntent)
                    }
                    // 重算并重排所有闹钟；若刚好有节点到期则发送提醒并响铃。
                    if (repo.recomputeAndSync(System.currentTimeMillis())) {
                        repo.ringForDuration()
                    }
                }
            } catch (t: Throwable) {
                // 兜底：重算失败时补排下一次闹钟，避免提醒链路彻底中断。
                runCatching { context.appContainer.repository.scheduleFallbackNextAlarm() }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}