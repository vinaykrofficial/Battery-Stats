package com.batterytracker.data.repository

import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeSessionDao
import kotlinx.coroutines.flow.Flow

class ChargeRepository(private val dao: ChargeSessionDao) {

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

    suspend fun deleteAll() = dao.deleteAll()
}
