package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        OperatorEntity::class,
        TelemetryLogEntity::class,
        PumpFillingSessionEntity::class,
        CommandLogEntity::class,
        ModeHistoryEntity::class,
        AlertLogEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun operatorDao(): OperatorDao
    abstract fun telemetryLogDao(): TelemetryLogDao
    abstract fun pumpFillingSessionDao(): PumpFillingSessionDao
    abstract fun commandLogDao(): CommandLogDao
    abstract fun modeHistoryDao(): ModeHistoryDao
    abstract fun alertLogDao(): AlertLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ship_water_monitoring.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
