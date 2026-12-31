package com.batterytracker.data.repository

import androidx.room.withTransaction
import com.batterytracker.data.db.BatteryUsageDao
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeSessionDao
import com.batterytracker.data.db.ChargeTelemetryDao
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.data.db.DischargeSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

class ChargeRepository(
    private val dao: ChargeSessionDao,
    private val telemetryDao: ChargeTelemetryDao? = null,
    private val usageDao: BatteryUsageDao? = null,
    private val database: ChargeDatabase? = null
) {

    suspend fun <T> runInTransaction(block: suspend () -> T): T {
        val db = database
        return if (db != null) {
            db.withTransaction { block() }
        } else {
            block()
        }
    }

    suspend fun insert(session: ChargeSession): Long = dao.insert(session)

    suspend fun update(session: ChargeSession) = dao.update(session)

    fun getSessionsForDate(date: String): Flow<List<ChargeSession>> =
        dao.getSessionsForDate(date)

    fun getSessionsRelevantForDay(date: String, dayStartMs: Long, dayEndMs: Long): Flow<List<ChargeSession>> =
        dao.getSessionsRelevantForDay(date, dayStartMs, dayEndMs)

    fun getAllSessions(): Flow<List<ChargeSession>> = dao.getAllSessions()

    suspend fun getAllSessionsOnce(): List<ChargeSession> = dao.getAllSessionsOnce()

    fun getSessionsInRange(startDate: String, endDate: String): Flow<List<ChargeSession>> =
        dao.getSessionsInRange(startDate, endDate)

    fun getSessionsForMonth(yearMonthPrefix: String): Flow<List<ChargeSession>> =
        dao.getSessionsForMonth(yearMonthPrefix)

    suspend fun getActiveSession(): ChargeSession? = dao.getActiveSession()

    suspend fun getAllActiveSessions(): List<ChargeSession> = dao.getAllActiveSessions()

    fun getDatesWithSessions(): Flow<List<String>> = dao.getDatesWithSessions()

    fun getCountForDate(date: String): Flow<Int> = dao.getCountForDate(date)

    suspend fun deleteById(id: Long) = dao.deleteById(id)

    suspend fun deleteAll() {
        telemetryDao?.deleteAll()
        usageDao?.deleteAllSamples()
        usageDao?.deleteAllDischarges()
        usageDao?.deleteAllCareRecords()
        dao.deleteAll()
    }

    suspend fun insertTelemetry(point: ChargeTelemetryPoint): Long =
        telemetryDao?.insert(point) ?: -1L

    fun getTelemetryForSession(sessionId: Long): Flow<List<ChargeTelemetryPoint>> =
        telemetryDao?.getTelemetryForSession(sessionId) ?: flowOf(emptyList())

    fun getTelemetryForDate(date: String): Flow<List<ChargeTelemetryPoint>> =
        telemetryDao?.getTelemetryForDate(date) ?: flowOf(emptyList())

    suspend fun getLatestTelemetryForSession(sessionId: Long): ChargeTelemetryPoint? =
        telemetryDao?.getLatestPointForSession(sessionId)

    suspend fun getTelemetryListForSession(sessionId: Long): List<ChargeTelemetryPoint> =
        telemetryDao?.getTelemetryListForSession(sessionId) ?: emptyList()

    suspend fun deleteTelemetryForSession(sessionId: Long) {
        telemetryDao?.deleteTelemetryForSession(sessionId)
    }

    suspend fun getAllTelemetryOnce(): List<ChargeTelemetryPoint> =
        telemetryDao?.getAllTelemetryOnce() ?: emptyList()

    // --- Discharge, Screen-On, Deep Sleep & Daily Care tracking ---

    suspend fun insertDischarge(session: DischargeSession): Long =
        usageDao?.insertDischarge(session) ?: -1L

    suspend fun updateDischarge(session: DischargeSession) {
        usageDao?.updateDischarge(session)
    }

    suspend fun getActiveDischargeSession(): DischargeSession? =
        usageDao?.getActiveDischargeSession()

    suspend fun getAllDischargeSessionsOnce(): List<DischargeSession> =
        usageDao?.getAllDischargeSessionsOnce() ?: emptyList()

    suspend fun getAllDischargeSamplesOnce(): List<DischargeSample> =
        usageDao?.getAllDischargeSamplesOnce() ?: emptyList()

    suspend fun getAllCareRecordsOnce(): List<DailyCareRecord> =
        usageDao?.getAllCareRecordsOnce() ?: emptyList()

    fun observeActiveDischargeSession(): Flow<DischargeSession?> =
        usageDao?.observeActiveDischargeSession() ?: flowOf(null)

    fun observeRecentDischarges(limit: Int = 40): Flow<List<DischargeSession>> =
        usageDao?.observeRecentDischarges(limit) ?: flowOf(emptyList())

    fun observeFullDischarges(limit: Int = 20): Flow<List<DischargeSession>> =
        usageDao?.observeFullDischarges(limit) ?: flowOf(emptyList())

    suspend fun insertDischargeSample(sample: DischargeSample): Long =
        usageDao?.insertSample(sample) ?: -1L

    fun observeSamplesForDischarge(sessionId: Long): Flow<List<DischargeSample>> =
        usageDao?.observeSamplesForDischarge(sessionId) ?: flowOf(emptyList())

    suspend fun getLatestSampleForDischarge(sessionId: Long): DischargeSample? =
        usageDao?.getLatestSampleForDischarge(sessionId)

    suspend fun getCareRecord(date: String): DailyCareRecord? =
        usageDao?.getCareRecord(date)

    suspend fun upsertCareRecord(record: DailyCareRecord) {
        usageDao?.upsertCareRecord(record)
    }

    fun observeCareRecordsInRange(startDate: String, endDate: String): Flow<List<DailyCareRecord>> =
        usageDao?.observeCareRecordsInRange(startDate, endDate) ?: flowOf(emptyList())
}
