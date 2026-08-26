package com.carsick.recorder.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.carsick.recorder.core.TimeCalculator
import com.carsick.recorder.notification.NotificationHelper
import com.carsick.recorder.overlay.OverlayService
import com.carsick.recorder.scheduling.RecordingService
import com.carsick.recorder.scheduling.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 记录仓库：统一封装"状态 + 询问记录 + 闹钟 + 通知"的协同逻辑。
 *
 * 这是整个 App 的"大脑"。所有跨模块的状态变更都经过这里，
 * 以保证时间轴一致性（详见 [recomputeAndSync]）。
 *
 * 提醒策略：到点自动确认（无需用户手动点击），发送 1 条通知并循环播放铃声，
 * 只响完整整段后由 [ringForDuration] 停止。
 * 铃声短则循环至不超过 [Settings.ringDurationSeconds] 的完整段数（剩头不响），
 * 铃声比设定时长更长则最多响到设定时长即停止；停止由 [ringForDuration] 独立协程 + 自持 WakeLock 控制。
 */
class RecordRepository(
    private val context: Context,
    private val prefs: AppPrefs,
    private val dao: InquiryRecordDao,
    private val scheduler: ReminderScheduler,
    private val notifier: NotificationHelper
) {
    val settings: Flow<Settings> = prefs.settings
    val recordState: Flow<RecordState> = prefs.recordState

    /** 当前响铃停止定时器；新铃声开始时取消旧的，从根上杜绝旧定时器干扰新铃声。 */
    private val ringJobLock = Any()
    private var ringJob: Job? = null

    // ============================ 记录生命周期 ============================

    /**
     * 开始一次新记录。
     * @param baseTime 基准时间戳；时间轴由它推导，所有提醒 = baseTime + index*interval。
     * @param intervalMs 提醒间隔（毫秒）。
     */
    suspend fun startRecording(baseTime: Long, intervalMs: Long) {
        // 若存在旧会话，归档其未确认记录为错过。
        val prev = prefs.recordState.first()
        if (prev.isActive) {
            dao.markPendingAsMissed(prev.sessionStart)
        }
        val now = System.currentTimeMillis()
        val sessionStart = now
        prefs.updateState {
            RecordState(
                status = RecordStatus.RECORDING,
                baseTime = baseTime,
                intervalMs = intervalMs,
                sessionStart = sessionStart
            )
        }
        startService(baseTime, (intervalMs / 60_000L).toInt())
        startOverlay(baseTime, intervalMs)
        if (recomputeAndSync(now)) ringForDuration()
    }

    /** 暂停：取消所有闹钟与提醒通知，停止前台服务，但保留记录与基准时间。 */
    suspend fun pauseRecording() {
        val state = prefs.recordState.first()
        if (state.status != RecordStatus.RECORDING) return
        prefs.updateState { it.copy(status = RecordStatus.PAUSED) }
        scheduler.cancelAll(state.sessionStart)
        notifier.cancelAllReminder()
        stopService()
        stopOverlay()
    }

    /**
     * 恢复。
     * @param continueTimeline true=沿用原基准时间轴；false=以当前时刻为新基准重新开始。
     */
    suspend fun resumeRecording(continueTimeline: Boolean) {
        val state = prefs.recordState.first()
        if (state.status != RecordStatus.PAUSED) return
        val now = System.currentTimeMillis()
        if (continueTimeline) {
            prefs.updateState { it.copy(status = RecordStatus.RECORDING) }
            startService(state.baseTime, (state.intervalMs / 60_000L).toInt())
            startOverlay(state.baseTime, state.intervalMs)
            if (recomputeAndSync(now)) ringForDuration()
        } else {
            // 重新开始：旧会话未确认记录标记错过，开启新会话。
            dao.markPendingAsMissed(state.sessionStart)
            val newSession = now
            prefs.updateState {
                RecordState(
                    status = RecordStatus.RECORDING,
                    baseTime = now,
                    intervalMs = state.intervalMs,
                    sessionStart = newSession
                )
            }
            startService(now, (state.intervalMs / 60_000L).toInt())
            startOverlay(now, state.intervalMs)
            if (recomputeAndSync(now)) ringForDuration()
        }
    }

    /** 结束记录：归档未确认记录，取消所有闹钟与通知，停止服务。 */
    suspend fun endRecording() {
        val state = prefs.recordState.first()
        dao.markPendingAsMissed(state.sessionStart)
        prefs.updateState { it.copy(status = RecordStatus.ENDED) }
        scheduler.cancelAll(state.sessionStart)
        notifier.cancelAllReminder()
        stopService()
        stopOverlay()
    }

    /** 重置为未开始（清空当前会话记录，便于开始下一次全新记录）。 */
    suspend fun resetToNotStarted() {
        val state = prefs.recordState.first()
        scheduler.cancelAll(state.sessionStart)
        notifier.cancelAllReminder()
        stopService()
        stopOverlay()
        dao.deleteSession(state.sessionStart)
        prefs.updateState { RecordState() }
    }

    // ============================ 自动确认与重算 ============================

    /**
     * 核心：根据系统当前时间重算并同步"记录/通知/闹钟"。
     *
     * 关键不变量：
     * - 时间轴永远由 baseTime 推导，不依赖任何"上次提醒时间"。
     * - 到期的最新节点（latestDue）自动标记为 CONFIRMED（无需用户手动确认），
     *   并发送 1 条通知、开始循环响铃（响铃停止由调用方 [ringForDuration] 控制）。
     * - 早于 latestDue 的未确认节点标记为 MISSED（错过）。
     * - 仅当"新创建"记录时才发送通知；App 打开重算不会重复通知。
     * - 下一次理论闹钟固定排在 baseTime + (latestDue+1)*interval。
     * - 该方法幂等：闹钟触发、App 打开、开机恢复均可安全调用，重复调用不会产生重复记录或漂移。
     *
     * @param now 当前系统时间戳。
     */
    suspend fun recomputeAndSync(now: Long): Boolean {
        val state = prefs.recordState.first()
        if (state.status != RecordStatus.RECORDING) return false

        val latestDue = TimeCalculator.latestDueIndex(state.baseTime, state.intervalMs, now)
        val settings = prefs.settings.first()

        if (latestDue < 0) {
            // 基准时间在未来：尚未有任何节点到期。排定首个节点闹钟，清除残留提醒。
            notifier.cancelAllReminder()
            val firstTime = TimeCalculator.theoreticalTime(state.baseTime, state.intervalMs, 0)
            scheduler.scheduleTheoretical(firstTime, state.sessionStart)
            return false
        }

        var shouldNotify = false
        var notifyIndex = 0
        var notifyTheoreticalTime = 0L

        // 1. 补全/归档到期节点：保证 0..latestDue 都有记录，latestDue 为 CONFIRMED。
        //    批量查询当前会话所有记录构建 index 映射，避免 N 次串行 DB 查询拖慢首条通知。
        //    会话越长（latestDue 越大），串行查询的累积延迟越严重，批量查询将其降为 O(1) 次。
        val existingByIndex = dao.getSession(state.sessionStart).associateBy { it.index }
        for (k in 0..latestDue) {
            val existing = existingByIndex[k]
            if (existing == null) {
                val theo = TimeCalculator.theoreticalTime(state.baseTime, state.intervalMs, k)
                if (k == latestDue) {
                    // 最新到期节点：自动确认。若距今超过一个间隔则视为已错过（不通知）。
                    val overdueMs = now - theo
                    if (overdueMs > state.intervalMs) {
                        dao.insert(
                            InquiryRecordEntity(
                                sessionStart = state.sessionStart,
                                index = k,
                                theoreticalTime = theo,
                                confirmedTime = null,
                                status = InquiryStatus.MISSED
                            )
                        )
                    } else {
                        dao.insert(
                            InquiryRecordEntity(
                                sessionStart = state.sessionStart,
                                index = k,
                                theoreticalTime = theo,
                                confirmedTime = now,
                                status = InquiryStatus.CONFIRMED
                            )
                        )
                        shouldNotify = true
                        notifyIndex = k
                        notifyTheoreticalTime = theo
                    }
                } else {
                    // 更早的到期节点 → 错过。
                    dao.insert(
                        InquiryRecordEntity(
                            sessionStart = state.sessionStart,
                            index = k,
                            theoreticalTime = theo,
                            confirmedTime = null,
                            status = InquiryStatus.MISSED
                        )
                    )
                }
            } else {
                // 记录已存在：自动确认旧版遗留的 PENDING 记录（静默，不通知）。
                if (existing.status == InquiryStatus.PENDING) {
                    if (k < latestDue) {
                        dao.updateStatus(existing.id, InquiryStatus.MISSED)
                    } else {
                        dao.markStatus(existing.id, InquiryStatus.CONFIRMED, now)
                    }
                }
            }
        }

        // 2. 发送提醒通知（到点立即）并开始循环响铃（铃声停止由调用方 ringForDuration 控制）。
        if (shouldNotify) {
            Log.d(TAG, "recomputeAndSync: notify index=$notifyIndex latestDue=$latestDue")
            // 清理上一周期的提醒残留，再发本周期通知。
            notifier.cancelAllReminder()
            notifier.showReminder(
                baseTime = state.baseTime,
                index = notifyIndex,
                theoreticalTime = notifyTheoreticalTime,
                settings = settings
            )
        }

        // 3. 排定下一次理论闹钟（固定基于 baseTime，绝不漂移）。
        val nextIndex = latestDue + 1
        val nextTime = TimeCalculator.theoreticalTime(state.baseTime, state.intervalMs, nextIndex)
        scheduler.scheduleTheoretical(nextTime, state.sessionStart)

        return shouldNotify
    }

    /**
     * 响铃自定义时长：铃声已由 [NotificationHelper.showReminder] 开始**循环**播放。
     * 本方法计算"不超过 [Settings.ringDurationSeconds] 的完整段数"后停止：
     * - 铃声比设定时长短：响 floor(设定时长 / 单次时长) 个完整段（剩头不响）；
     * - 铃声比设定时长长（或读不到时长）：最多响到设定时长即停止，绝不"响一整首"导致一直响。
     *
     * 不阻塞调用方（goAsync 广播窗口约 10s，不足以覆盖最长 60s 的响铃），因此：
     * - 用独立协程 [scope]，生命周期不随广播接收器/界面结束；
     * - 自行持有 [PowerManager.PARTIAL_WAKE_LOCK] 覆盖整个等待，确保 Doze 下
     *   `delay` 准时唤醒并按时停止铃声（MediaPlayer 自带音频 WakeLock 保证出声）；
     * - 停止前校验「代次」：期间被新铃声取代或用户经全屏提醒页手动停止时代次已变化，
     *   本定时器不再执行停止动作，交给新持有者负责。
     */
    fun ringForDuration() {
        val job = scope.launch {
            val settings = prefs.settings.first()
            if (!settings.sound) {
                notifier.stopAlert()
                return@launch
            }
            val requestedMs = settings.ringDurationSeconds.coerceIn(1, Settings.RING_DURATION_MAX) * 1000L
            val singleMs = notifier.currentRingDurationMs()
            val totalMs = if (singleMs > 0L && singleMs < requestedMs) {
                // 短铃声：完整段数响铃，剩头不响。
                (requestedMs / singleMs) * singleMs
            } else {
                // 长铃声（或读不到时长）：按设定时长截断，不响完整首。
                requestedMs
            }
            val generation = notifier.currentRingGeneration()
            Log.d(TAG, "ringForDuration: requested=${requestedMs}ms single=${singleMs}ms total=${totalMs}ms gen=$generation")
            val wl = acquireRingWakeLock(totalMs)
            try {
                delay(totalMs)
                // 到点：仍是本代铃声才停止。代次已变化说明新铃声已开始
                // 或用户已手动停止（[stopRingingNow]），均由新持有者处理。
                if (notifier.currentRingGeneration() == generation) {
                    notifier.stopAlert()
                }
            } finally {
                runCatching { if (wl.isHeld) wl.release() }
            }
        }
        // 新铃声开始：取消上一个停止定时器（其代次校验也会失配，双保险）。
        synchronized(ringJobLock) {
            ringJob?.cancel()
            ringJob = job
        }
    }

    /**
     * 立即停止当前响铃（全屏提醒页"停止铃声"按钮入口）：
     * 取消停止定时器并停止铃声。
     */
    fun stopRingingNow() {
        synchronized(ringJobLock) {
            ringJob?.cancel()
            ringJob = null
        }
        notifier.stopAlert()
    }

    /**
     * 触发一次与正式到点完全一致的提醒（1 条通知 + 循环响铃指定时长），
     * 供设置页"发送测试提醒"使用。
     */
    suspend fun triggerTestReminder() {
        Log.d(TAG, "triggerTestReminder")
        val settings = prefs.settings.first()
        val now = System.currentTimeMillis()
        notifier.cancelAllReminder()
        // 测试时以"已过 2 小时 5 分"为样例展示（模拟 2h5m 前开始的基准时间）。
        notifier.showReminder(
            baseTime = now - (2 * 60 + 5) * 60_000L,
            index = 0,
            theoreticalTime = now,
            settings = settings
        )
        ringForDuration()
    }

    /**
     * 将用户在系统铃声选择器中选定的铃声复制到应用私有目录，返回可永久播放的 URI 字符串。
     *
     * 选择器返回的 content:// URI 只附带**临时**读权限：进程被强停/杀死（如响铃中划掉后台）
     * 或设备重启后权限即被系统收回，届时 MediaPlayer 无法再打开该 URI——表现为
     * "响铃中退出 App，下一次响铃回退默认铃声"。复制到私有目录后 App 永久可读，
     * 不受进程重启、强停、重启设备影响。
     * 复制失败时返回原始 URI 字符串（退回旧行为）。
     */
    suspend fun persistRingtone(picked: Uri): String = withContext(Dispatchers.IO) {
        val dir = context.filesDir
        val dest = File(dir, "custom_ringtone")
        val tmp = File(dir, "custom_ringtone.tmp")
        try {
            val input = context.contentResolver.openInputStream(picked)
                ?: return@withContext picked.toString()
            // 先写临时文件再原子替换，避免复制中途失败留下损坏的铃声文件。
            input.use { src -> tmp.outputStream().use { out -> src.copyTo(out) } }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                Log.e(TAG, "persistRingtone: rename failed")
                runCatching { tmp.delete() }
                return@withContext picked.toString()
            }
            Log.d(TAG, "persistRingtone: ${dest.length()} bytes -> ${Uri.fromFile(dest)}")
            Uri.fromFile(dest).toString()
        } catch (t: Throwable) {
            Log.e(TAG, "persistRingtone: copy failed, keep original uri: $picked", t)
            runCatching { tmp.delete() }
            picked.toString()
        }
    }

    private fun acquireRingWakeLock(totalMs: Long): PowerManager.WakeLock {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "carsick:ring").apply {
            setReferenceCounted(false)
            acquire(totalMs + 2000L) // 余量 2s，防止整点超时前未 stopAlert。
        }
    }

    /**
     * 兜底重排下一次闹钟：当 [recomputeAndSync] 异常失败、下一次闹钟未被排定时调用，
     * 确保提醒链路不会因单次失败而彻底中断。基于当前状态从 baseTime 重新推导下一次理论时间。
     */
    suspend fun scheduleFallbackNextAlarm() {
        val state = prefs.recordState.first()
        if (state.status != RecordStatus.RECORDING) return
        val now = System.currentTimeMillis()
        val latestDue = TimeCalculator.latestDueIndex(state.baseTime, state.intervalMs, now)
        val nextTime = TimeCalculator.theoreticalTime(
            state.baseTime, state.intervalMs, latestDue + 1
        )
        scheduler.scheduleTheoretical(nextTime, state.sessionStart)
    }

    // ============================ 前台服务 ============================

    private fun startService(baseTime: Long, intervalMin: Int) {
        val intent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
            putExtra(RecordingService.EXTRA_BASE_TIME, baseTime)
            putExtra(RecordingService.EXTRA_INTERVAL_MIN, intervalMin)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    /**
     * 若当前正在记录中，确保前台服务在运行。
     *
     * 用于闹钟触发后对抗国产 ROM 的后台清理：进程被杀后下一次闹钟唤醒时，
     * 重新拉起前台服务以恢复进程优先级。即使服务已在运行，重复 start 也不会有副作用。
     */
    suspend fun ensureServiceAliveIfRecording() {
        val state = prefs.recordState.first()
        if (state.status == RecordStatus.RECORDING) {
            try {
                startService(state.baseTime, (state.intervalMs / 60_000L).toInt())
            } catch (_: Throwable) {
                // 后台启动服务受限时忽略；闹钟与时间重算仍能保证提醒不丢。
            }
        }
    }

    private fun stopService() {
        context.stopService(Intent(context, RecordingService::class.java))
    }

    // ============================ 悬浮窗 ============================

    /**
     * 启动环形倒计时悬浮窗。需用户已授予"显示在其他应用上层"权限，
     * 否则 [OverlayService] 内部会静默跳过添加 View。
     *
     * 本方法只在用户主动操作（开始/恢复记录）时调用，属于前台启动，不受后台服务限制。
     */
    private fun startOverlay(baseTime: Long, intervalMs: Long) {
        val intent = Intent(context, OverlayService::class.java).apply {
            putExtra(OverlayService.EXTRA_BASE_TIME, baseTime)
            putExtra(OverlayService.EXTRA_INTERVAL_MS, intervalMs)
        }
        try {
            context.startService(intent)
        } catch (_: Throwable) {
            // 后台启动受限或无权限时忽略，不影响核心提醒功能。
        }
    }

    private fun stopOverlay() {
        runCatching { context.stopService(Intent(context, OverlayService::class.java)) }
    }

    companion object {
        private const val TAG = "CarsickRepo"

        /** 响铃停止等长耗时操作使用的独立协程作用域，生命周期不随广播接收器/界面结束。 */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
