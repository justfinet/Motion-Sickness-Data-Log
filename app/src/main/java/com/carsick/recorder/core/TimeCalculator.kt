package com.carsick.recorder.core

import java.util.Calendar

/**
 * 时间计算核心模块（纯函数，无副作用）。
 *
 * 设计原则：
 * - 所有提醒时间都基于 [baseTime]（基准时间）计算：第 N 次提醒 = baseTime + N * interval。
 *   其中第 1 次 = baseTime（即 N=0）。所有计算使用绝对时间戳，绝不依赖"上次提醒时间"累加，
 *   从而保证即使某次通知延迟或 App 被杀，后续提醒时间轴也不会漂移。
 * - 一切计算以 [System.currentTimeMillis] 为准，UI 的"已经过"也用真实系统时间，
 *   不使用 Timer 累加。
 *
 * 术语：
 * - index（0-based）：第 index+1 次询问对应时间 baseTime + index * interval。
 */
object TimeCalculator {

    /**
     * 距离基准时间已过去的毫秒数。若基准时间在未来，返回 0（尚未开始计时）。
     */
    fun elapsedMs(baseTime: Long, now: Long): Long {
        val diff = now - baseTime
        return if (diff < 0) 0L else diff
    }

    /**
     * 第 [index] 次（0-based）的理论提醒时间戳。
     */
    fun theoreticalTime(baseTime: Long, intervalMs: Long, index: Int): Long {
        return baseTime + index.toLong() * intervalMs
    }

    /**
     * 当前已经"到期"的最新一次提醒的 0-based index。
     * - 若基准时间在未来（elapsed < 0），返回 -1（尚无任何提醒到期）。
     * - 否则返回 floor(elapsed / interval)，即时间已经走过的最近一个理论节点。
     *
     * 例：baseTime=12:03, interval=5min, now=12:18:35 → elapsed=15min35s → 返回 3（第4次）。
     */
    fun latestDueIndex(baseTime: Long, intervalMs: Long, now: Long): Int {
        val elapsed = now - baseTime
        if (elapsed < 0) return -1
        return (elapsed / intervalMs).toInt()
    }

    /**
     * 下一次（尚未到期）提醒的 0-based index。
     * - 若基准时间在未来，下一次就是第 0 次（index=0）。
     * - 否则为 latestDueIndex + 1。
     */
    fun nextIndex(baseTime: Long, intervalMs: Long, now: Long): Int {
        return latestDueIndex(baseTime, intervalMs, now) + 1
    }

    /**
     * 下一次提醒的理论时间戳。
     */
    fun nextTheoreticalTime(baseTime: Long, intervalMs: Long, now: Long): Long {
        return theoreticalTime(baseTime, intervalMs, nextIndex(baseTime, intervalMs, now))
    }

    /**
     * 距离下一次提醒的毫秒数（可为负数表示已过期，调用方按需处理）。
     */
    fun distanceToNext(baseTime: Long, intervalMs: Long, now: Long): Long {
        return nextTheoreticalTime(baseTime, intervalMs, now) - now
    }

    /**
     * 将基准时间设置到指定 [hourOfDay]:[minute]（秒/毫秒清零），返回当天对应的时间戳。
     * 若该时刻已过，仍返回该时刻（由调用方决定是否允许未来的基准时间）。
     */
    fun baseTimeFromClock(hourOfDay: Int, minute: Int): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, hourOfDay)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * 把毫秒数格式化为 HH:MM:SS。
     */
    fun formatHms(ms: Long): String {
        val totalSeconds = ms / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return "%02d:%02d:%02d".format(h, m, s)
    }

    /**
     * 把毫秒数格式化为 M:SS 或 MM:SS（用于"距离下一次"较短的展示）。
     */
    fun formatCountdown(ms: Long): String {
        val clamped = if (ms < 0) 0L else ms
        val totalSeconds = clamped / 1000
        val m = totalSeconds / 60
        val s = totalSeconds % 60
        return "%02d:%02d".format(m, s)
    }

    /**
     * 把时间戳格式化为 HH:MM（用于理论询问时间、下一次询问展示）。
     */
    fun formatHm(ts: Long): String {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ts
        return "%02d:%02d".format(
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
    }

    /**
     * 把毫秒时长格式化为中文"X小时X分"（不足 1 小时为"X分钟"），用于已过时间展示。
     */
    fun formatElapsedCn(ms: Long): String {
        val clamped = if (ms < 0) 0L else ms
        val totalMinutes = clamped / 60_000
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return when {
            h > 0 && m > 0 -> "${h}小时${m}分"
            h > 0 -> "${h}小时"
            else -> "${m}分钟"
        }
    }

    /**
     * 把时间戳格式化为 HH:MM:SS（用于当前时间展示）。
     */
    fun formatHmsClock(ts: Long): String {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ts
        return "%02d:%02d:%02d".format(
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            cal.get(Calendar.SECOND)
        )
    }
}
