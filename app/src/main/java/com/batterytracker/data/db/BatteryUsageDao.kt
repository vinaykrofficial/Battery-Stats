package com.batterytracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BatteryUsageDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDischarge(session: DischargeSession): Long

    @Update
    suspend fun updateDischarge(session: DischargeSession)

    @Query("SELECT * FROM discharge_sessions WHERE endTime IS NULL ORDER BY startTime DESC LIMIT 1")
    suspend fun getActiveDischargeSession(): DischargeSession?

    @Query("SELECT * FROM discharge_sessions WHERE endTime IS NULL ORDER BY startTime DESC LIMIT 1")
    fun observeActiveDischargeSession(): Flow<DischargeSession?>

    @Query("SELECT * FROM discharge_sessions ORDER BY startTime DESC LIMIT :limit")
    fun observeRecentDischarges(limit: Int = 40): Flow<List<DischargeSession>>

    @Query("SELECT * FROM discharge_sessions ORDER BY startTime ASC")
    suspend fun getAllDischargeSessionsOnce(): List<DischargeSession>

    @Query("SELECT * FROM discharge_samples ORDER BY timestamp ASC")
    suspend fun getAllDischargeSamplesOnce(): List<DischargeSample>

    @Query("SELECT * FROM daily_care_records ORDER BY date ASC")
    suspend fun getAllCareRecordsOnce(): List<DailyCareRecord>

    @Query("SELECT * FROM discharge_sessions WHERE fromFull = 1 ORDER BY startTime DESC LIMIT :limit")
    fun observeFullDischarges(limit: Int = 20): Flow<List<DischargeSession>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSample(sample: DischargeSample): Long

    @Query("SELECT * FROM discharge_samples WHERE dischargeSessionId = :sessionId ORDER BY timestamp ASC")
    fun observeSamplesForDischarge(sessionId: Long): Flow<List<DischargeSample>>

    @Query("SELECT * FROM discharge_samples WHERE dischargeSessionId = :sessionId ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestSampleForDischarge(sessionId: Long): DischargeSample?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCareRecord(record: DailyCareRecord)

    @Query("SELECT * FROM daily_care_records WHERE date = :date LIMIT 1")
    suspend fun getCareRecord(date: String): DailyCareRecord?

    @Query("SELECT * FROM daily_care_records WHERE date >= :startDate AND date <= :endDate ORDER BY date ASC")
    fun observeCareRecordsInRange(startDate: String, endDate: String): Flow<List<DailyCareRecord>>

    @Query("SELECT * FROM daily_care_records ORDER BY date DESC LIMIT :limit")
    suspend fun getRecentCareRecords(limit: Int): List<DailyCareRecord>

    @Query("DELETE FROM discharge_samples")
    suspend fun deleteAllSamples()

    @Query("DELETE FROM discharge_sessions")
    suspend fun deleteAllDischarges()

    @Query("DELETE FROM daily_care_records")
    suspend fun deleteAllCareRecords()
}
