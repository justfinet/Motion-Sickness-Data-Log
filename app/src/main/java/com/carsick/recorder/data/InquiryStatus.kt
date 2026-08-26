package com.carsick.recorder.data

/**
 * 单次询问记录的状态。
 * - [PENDING]：理论时间已到，等待用户点击"已完成"。
 * - [CONFIRMED]：用户已确认完成。
 * - [MISSED]：理论时间已过且最终未被确认（用于历史归档）。
 */
enum class InquiryStatus { PENDING, CONFIRMED, MISSED }
