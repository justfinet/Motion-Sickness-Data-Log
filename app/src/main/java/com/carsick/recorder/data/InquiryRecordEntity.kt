package com.carsick.recorder.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

/**
 * Room 实体：单次询问记录。
 *
 * 设计见 [InquiryStatus]；字段含义见实体字段注释。
 *
 * 唯一约束：(sessionStart, index) 组合唯一，防止重复插入同一理论节点，
 * 从而保证"重复提醒不会产生重复的询问记录"。
 */
@Entity(
    tableName = "inquiry_records",
    indices = [androidx.room.Index(value = ["sessionStart", "index"], unique = true)]
)
data class InquiryRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionStart: Long,
    val index: Int,
    val theoreticalTime: Long,
    val confirmedTime: Long?,
    val status: InquiryStatus
)

class InquiryStatusConverter {
    @TypeConverter
    fun toDb(value: InquiryStatus): String = value.name

    @TypeConverter
    fun fromDb(value: String): InquiryStatus = InquiryStatus.valueOf(value)
}
