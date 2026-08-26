package com.carsick.recorder.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [InquiryRecordEntity::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(InquiryStatusConverter::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun inquiryDao(): InquiryRecordDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "carsick.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
    }
}
