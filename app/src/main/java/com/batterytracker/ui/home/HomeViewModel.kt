package com.batterytracker.ui.home

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.map
import androidx.lifecycle.switchMap
import androidx.lifecycle.viewModelScope
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSession
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.utils.BatteryUtils
import kotlinx.coroutines.launch

class HomeViewModel(private val repository: ChargeRepository) : ViewModel() {

    private val _todayDate = MutableLiveData(BatteryUtils.todayDateString())

    val todaySessions: LiveData<List<ChargeSession>> = _todayDate.switchMap { today ->
        val (dayStart, dayEnd) = BatteryUtils.dayBoundsMillis(today)
        repository.getSessionsRelevantForDay(today, dayStart, dayEnd).asLiveData()
    }

    val allSessions: LiveData<List<ChargeSession>> = repository.getAllSessions().asLiveData()

    val recentCareRecords: LiveData<List<DailyCareRecord>> =
        repository.observeCareRecordsInRange(BatteryUtils.dateMinusDays(14), BatteryUtils.todayDateString())
            .asLiveData()

    val activeDischarge: LiveData<DischargeSession?> =
        repository.observeActiveDischargeSession().asLiveData()

    val todayCount: LiveData<Int> = todaySessions.map { sessions ->
        computeTodayCount(sessions, _todayDate.value ?: BatteryUtils.todayDateString())
    }

    val totalPercentAdded: LiveData<Int> = todaySessions.map { sessions ->
        computeTodayPercentAdded(sessions, _todayDate.value ?: BatteryUtils.todayDateString())
    }

    val totalDurationMs: LiveData<Long> = todaySessions.map { sessions ->
        val today = _todayDate.value ?: BatteryUtils.todayDateString()
        val (dayStart, dayEnd) = BatteryUtils.dayBoundsMillis(today)
        computeTodayDurationMs(sessions, dayStart, dayEnd, System.currentTimeMillis())
    }

    fun refreshToday() {
        val current = BatteryUtils.todayDateString()
        if (_todayDate.value != current) {
            _todayDate.value = current
        }
    }

    fun deleteSession(id: Long) {
        viewModelScope.launch {
            repository.deleteById(id)
        }
    }

    fun restoreSession(session: ChargeSession) {
        viewModelScope.launch {
            repository.insert(session)
        }
    }

    companion object {
        /** Count and percentage gain belong to the date on which a charge began. */
        fun computeTodayCount(sessions: List<ChargeSession>, date: String): Int =
            sessions.count { it.date == date }

        fun computeTodayPercentAdded(sessions: List<ChargeSession>, date: String): Int =
            sessions.filter { it.date == date }.sumOf { session ->
                val end = session.endPercent ?: session.startPercent
                (end - session.startPercent).coerceAtLeast(0)
            }

        /** Attribute only the portion of each session that overlaps the selected calendar day. */
        fun computeTodayDurationMs(
            sessions: List<ChargeSession>,
            dayStartMs: Long,
            dayEndMs: Long,
            nowMs: Long
        ): Long = sessions.sumOf { session ->
            val sessionEnd = session.endTime ?: nowMs
            val overlapStart = maxOf(session.startTime, dayStartMs)
            val overlapEnd = minOf(sessionEnd, dayEndMs)
            (overlapEnd - overlapStart).coerceAtLeast(0L)
        }
    }
}

class HomeViewModelFactory(private val repository: ChargeRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(HomeViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return HomeViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
