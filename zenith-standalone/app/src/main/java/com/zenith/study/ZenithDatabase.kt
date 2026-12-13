package com.zenith.study

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal val ZENITH_DB_MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `hourly_calendar` (`id` INTEGER NOT NULL, `json` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    }
}

@Database(entities = [ZenithStateEntity::class, HourlyCalendarEntity::class], version = 2, exportSchema = true)
abstract class ZenithDatabase : RoomDatabase() {
    abstract fun zenithStateDao(): ZenithStateDao
    abstract fun hourlyCalendarDao(): HourlyCalendarDao
}
