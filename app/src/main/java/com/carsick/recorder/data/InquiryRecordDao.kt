package com.carsick.recorder.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface InquiryRecordDao {

    /**
     * 按 sessionStart 查询当前会话的所有询问记录，按 index 升序，供历史界面展示。
     * 注意：`index` 是 SQLite 保留字，SQL 中必须用反引号转义。
     */
    @Query("SELECT * FROM inquiry_records WHERE sessionStart = :sessionStart ORDER BY `index` ASC")
    suspend fun getSession(sessionStart: Long): List<InquiryRecordEntity>

    /**
     * 查询当前会话中最新（index 最大）的一条记录，用于恢复待确认状态。
     */
    @Query("SELECT * FROM inquiry_records WHERE sessionStart = :sessionStart ORDER BY `index` DESC LIMIT 1")
    suspend fun getLatest(sessionStart: Long): InquiryRecordEntity?

    /**
     * 查询当前会话中处于待确认状态的记录（最多应有一条）。
     */
    @Query("SELECT * FROM inquiry_records WHERE sessionStart = :sessionStart AND status = 'PENDING' ORDER BY `index` DESC LIMIT 1")
    suspend fun getPending(sessionStart: Long): InquiryRecordEntity?

    /**
     * 查询指定 index 的记录是否存在。
     */
    @Query("SELECT * FROM inquiry_records WHERE sessionStart = :sessionStart AND `index` = :index LIMIT 1")
    suspend fun getByIndex(sessionStart: Long, index: Int): InquiryRecordEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: InquiryRecordEntity): Long

    @Query("UPDATE inquiry_records SET status = :status, confirmedTime = :confirmedTime WHERE id = :id")
    suspend fun markStatus(id: Long, status: InquiryStatus, confirmedTime: Long?)

    @Query("UPDATE inquiry_records SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: InquiryStatus)

    /**
     * 结束/重启会话时，把所有仍待确认的记录标记为已错过（归档）。
     */
    @Query("UPDATE inquiry_records SET status = 'MISSED' WHERE sessionStart = :sessionStart AND status = 'PENDING'")
    suspend fun markPendingAsMissed(sessionStart: Long)

    @Query("DELETE FROM inquiry_records WHERE sessionStart = :sessionStart")
    suspend fun deleteSession(sessionStart: Long)

    @Query("DELETE FROM inquiry_records")
    suspend fun clearAll()
}
