package com.carsick.recorder.data

/**
 * 应用设置（持久化到 DataStore）。
 * [baseHour]/[baseMinute] 为新建记录时使用的默认基准时间。
 */
data class Settings(
    val baseHour: Int = 0,
    val baseMinute: Int = 0,
    val intervalMinutes: Int = 5,
    val sound: Boolean = true,
    val lockScreen: Boolean = true,
    /** 悬浮窗透明度 0.1~1。 */
    val overlayAlpha: Float = 0.8f,
    /** 提醒铃声 URI 字符串。空串 = 使用系统默认通知音。 */
    val ringtoneUri: String = "",
    /** 用户自选铃声的显示名（选择时记录），用于设置页展示。 */
    val ringtoneTitle: String = "",
    /** 响铃时长（秒）。铃声循环播放直到该时长。范围 1..[RING_DURATION_MAX]。 */
    val ringDurationSeconds: Int = 6
) {
    val intervalMs: Long get() = intervalMinutes.toLong() * 60_000L

    companion object {
        /** 响铃时长上限（秒）。 */
        const val RING_DURATION_MAX = 60
    }
}
