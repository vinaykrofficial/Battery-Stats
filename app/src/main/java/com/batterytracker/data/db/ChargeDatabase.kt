package com.batterytracker.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ChargeSession::class, ChargeTelemetryPoint::class],
    version = 3,
    exportSchema = false
)
abstract class ChargeDatabase : RoomDatabase() {

    abstract fun chargeSessionDao(): ChargeSessionDao
    abstract fun chargeTelemetryDao(): ChargeTelemetryDao

    companion object {
        @Volatile
        private var INSTANCE: ChargeDatabase? = null

        fun getInstance(context: Context): ChargeDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    ChargeDatabase::class.java,
                    "charge_database"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
