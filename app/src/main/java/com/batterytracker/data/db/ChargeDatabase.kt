package com.batterytracker.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ChargeSession::class,
        ChargeTelemetryPoint::class,
        DischargeSession::class,
        DischargeSample::class,
        DailyCareRecord::class
    ],
    version = 5,
    exportSchema = false
)
abstract class ChargeDatabase : RoomDatabase() {

    abstract fun chargeSessionDao(): ChargeSessionDao
    abstract fun chargeTelemetryDao(): ChargeTelemetryDao
    abstract fun batteryUsageDao(): BatteryUsageDao

    companion object {
        @Volatile
        private var INSTANCE: ChargeDatabase? = null

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `discharge_sessions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `startTime` INTEGER NOT NULL,
                        `endTime` INTEGER,
                        `startPercent` INTEGER NOT NULL,
                        `endPercent` INTEGER,
                        `startChargeUah` INTEGER NOT NULL,
                        `endChargeUah` INTEGER NOT NULL,
                        `screenOnMs` INTEGER NOT NULL,
                        `screenOffMs` INTEGER NOT NULL,
                        `deepSleepMs` INTEGER NOT NULL,
                        `wifiScreenOnMs` INTEGER NOT NULL,
                        `wifiScreenOffMs` INTEGER NOT NULL,
                        `mobileScreenOnMs` INTEGER NOT NULL,
                        `mobileScreenOffMs` INTEGER NOT NULL,
                        `fromFull` INTEGER NOT NULL,
                        `date` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `discharge_samples` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `dischargeSessionId` INTEGER NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `batteryPercent` INTEGER NOT NULL,
                        `isScreenOn` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_care_records` (
                        `date` TEXT PRIMARY KEY NOT NULL,
                        `timeAt100Ms` INTEGER NOT NULL,
                        `minPercentSeen` INTEGER NOT NULL,
                        `maxTempC` REAL NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Schema unchanged; triggers startup BatterySessionReconciler cleanup for orphaned sessions
            }
        }

        fun getInstance(context: Context): ChargeDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    ChargeDatabase::class.java,
                    "charge_database"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
