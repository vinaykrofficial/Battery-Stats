package com.batterytracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ChargeSessionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: ChargeSession): Long

    @Update
    suspend fun update(session: ChargeSession)

    @Query(
        "SELECT * FROM charge_sessions WHERE date = :date " +
            "OR (endTime IS NOT NULL AND endTime >= :dayStartMs AND endTime <= :dayEndMs) " +
            "OR endTime IS NULL " +
            "ORDER BY startTime DESC"
    )
    fun getSessionsRelevantForDay(date: String, dayStartMs: Long, dayEndMs: Long): Flow<List<ChargeSession>>

    @Query("SELECT * FROM charge_sessions WHERE date = :date ORDER BY startTime DESC")
    fun getSessionsForDate(date: String): Flow<List<ChargeSession>>

    @Query("SELECT * FROM charge_sessions ORDER BY startTime DESC")
    fun getAllSessions(): Flow<List<ChargeSession>>

    @Query("SELECT * FROM charge_sessions ORDER BY startTime DESC")
    suspend fun getAllSessionsOnce(): List<ChargeSession>

    @Query("SELECT * FROM charge_sessions WHERE date >= :startDate AND date <= :endDate ORDER BY startTime ASC")
    fun getSessionsInRange(startDate: String, endDate: String): Flow<List<ChargeSession>>

    @Query("SELECT * FROM charge_sessions WHERE date LIKE :yearMonthPrefix || '%' ORDER BY startTime ASC")
    fun getSessionsForMonth(yearMonthPrefix: String): Flow<List<ChargeSession>>

    @Query("SELECT * FROM charge_sessions WHERE endTime IS NULL ORDER BY startTime DESC LIMIT 1")
    suspend fun getActiveSession(): ChargeSession?

    @Query("SELECT * FROM charge_sessions WHERE endTime IS NULL ORDER BY startTime ASC")
    suspend fun getAllActiveSessions(): List<ChargeSession>

    @Query("SELECT DISTINCT date FROM charge_sessions ORDER BY date DESC")
    fun getDatesWithSessions(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM charge_sessions WHERE date = :date")
    fun getCountForDate(date: String): Flow<Int>

    @Query("DELETE FROM charge_sessions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM charge_sessions")
    suspend fun deleteAll()
}
