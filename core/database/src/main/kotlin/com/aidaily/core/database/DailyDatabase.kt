package com.aidaily.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        DraftEntity::class,
        CandidateEntity::class,
        TaskEntity::class,
        FollowUpEntity::class,
        BlockEntity::class,
        AdjustmentEntity::class,
        EventEntity::class,
        ReminderEntity::class,
        ScheduleMetaEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class DailyDatabase : RoomDatabase() {
    abstract fun dailyDao(): DailyDao

    companion object {
        const val DATABASE_NAME = "aidaily.db"

        fun build(context: Context): DailyDatabase =
            Room.databaseBuilder(context.applicationContext, DailyDatabase::class.java, DATABASE_NAME)
                .build()
    }
}
