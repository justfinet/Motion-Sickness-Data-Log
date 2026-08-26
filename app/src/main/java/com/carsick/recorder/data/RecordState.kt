package com.carsick.recorder.data

/** 记录会话的整体状态。 */
enum class RecordStatus { NOT_STARTED, RECORDING, PAUSED, ENDED }

/**
 * 当前记录会话的持久化状态。
 *
 * 关键：[baseTime] 与 [intervalMs] 决定整条时间轴；所有提醒时间均由二者推导，
 * 不依赖任何"上次提醒时间"。App 被杀/恢复后只需读取本状态 + 系统当前时间即可重算一切。
 *
 * [sessionStart] 用于关联 Room 中的询问记录；重新开始时间轴时会归档旧会话记录。
 */
data class RecordState(
    val status: RecordStatus = RecordStatus.NOT_STARTED,
    val baseTime: Long = 0L,
    val intervalMs: Long = 5L * 60_000L,
    val sessionStart: Long = 0L
) {
    val isRecording: Boolean get() = status == RecordStatus.RECORDING
    val isActive: Boolean get() = status == RecordStatus.RECORDING || status == RecordStatus.PAUSED
}
