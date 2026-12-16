package com.batterytracker.data.repository

import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeSessionDao
import com.batterytracker.data.db.ChargeTelemetryDao
import com.batterytracker.data.db.ChargeTelemetryPoint
import kotlinx.coroutines.flow.Flow

class ChargeRepository(
    private val dao: ChargeSessionDao,
    private val telemetryDao: ChargeTelemetryDao? = null
) {

    suspend fun insert(session: ChargeSession): Long = dao.insert(session)

    suspend fun update(session: ChargeSession) = dao.update(session)

    fun getSessionsForDate(date: String): Flow<List<ChargeSession>> =
        dao.getSessionsForDate(date)

    fun getAllSessions(): Flow<List<ChargeSession>> = dao.getAllSessions()

    suspend fun getAllSessionsOnce(): List<ChargeSession> = dao.getAllSessionsOnce()

    fun getSessionsInRange(startDate: String, endDate: String): Flow<List<ChargeSession>> =
        dao.getSessionsInRange(startDate, endDate)

    fun getSessionsForMonth(yearMonthPrefix: String): Flow<List<ChargeSession>> =
        dao.getSessionsForMonth(yearMonthPrefix)

    suspend fun getActiveSession(): ChargeSession? = dao.getActiveSession()

    fun getDatesWithSessions(): Flow<List<String>> = dao.getDatesWithSessions()

    fun getCountForDate(date: String): Flow<Int> = dao.getCountForDate(date)

    suspend fun deleteById(id: Long) = dao.deleteById(id)

    suspend fun deleteAll() {
        telemetryDao?.deleteAll()
        dao.deleteAll()
    }

    suspend fun insertTelemetry(point: ChargeTelemetryPoint): Long =
        telemetryDao?.insert(point) ?: -1L

    fun getTelemetryForSession(sessionId: Long): Flow<List<ChargeTelemetryPoint>> =
        telemetryDao?.getTelemetryForSession(sessionId) ?: kotlinx.coroutines.flow.flowOf(emptyList())

    fun getTelemetryForDate(date: String): Flow<List<ChargeTelemetryPoint>> =
        telemetryDao?.getTelemetryForDate(date) ?: kotlinx.coroutines.flow.flowOf(emptyList())

    suspend fun getLatestTelemetryForSession(sessionId: Long): ChargeTelemetryPoint? =
        telemetryDao?.getLatestPointForSession(sessionId)

    suspend fun getAllTelemetryOnce(): List<ChargeTelemetryPoint> =
        telemetryDao?.getAllTelemetryOnce() ?: emptyList()
}
