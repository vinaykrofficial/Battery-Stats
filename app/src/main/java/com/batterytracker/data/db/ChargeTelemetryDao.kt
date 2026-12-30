package com.batterytracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChargeTelemetryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(point: ChargeTelemetryPoint): Long

    @Query("SELECT * FROM charge_telemetry_points WHERE sessionId = :sessionId ORDER BY batteryPercent ASC, timestamp ASC")
    fun getTelemetryForSession(sessionId: Long): Flow<List<ChargeTelemetryPoint>>

    @Query("SELECT * FROM charge_telemetry_points WHERE date = :date ORDER BY batteryPercent ASC, timestamp ASC")
    fun getTelemetryForDate(date: String): Flow<List<ChargeTelemetryPoint>>

    @Query("SELECT * FROM charge_telemetry_points WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getTelemetryListForSession(sessionId: Long): List<ChargeTelemetryPoint>

    @Query("SELECT * FROM charge_telemetry_points WHERE sessionId = :sessionId ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestPointForSession(sessionId: Long): ChargeTelemetryPoint?

    @Query("DELETE FROM charge_telemetry_points WHERE sessionId = :sessionId")
    suspend fun deleteTelemetryForSession(sessionId: Long)

    @Query("SELECT * FROM charge_telemetry_points ORDER BY timestamp ASC")
    suspend fun getAllTelemetryOnce(): List<ChargeTelemetryPoint>

    @Query("DELETE FROM charge_telemetry_points")
    suspend fun deleteAll()
}
