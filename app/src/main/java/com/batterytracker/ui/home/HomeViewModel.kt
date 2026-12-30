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

    val todayCount: LiveData<Int> = todaySessions.map { it.size }

    val totalPercentAdded: LiveData<Int> = todaySessions.map { sessions ->
        sessions.sumOf { session ->
            val end = session.endPercent ?: session.startPercent
            maxOf(0, end - session.startPercent)
        }
    }

    val totalDurationMs: LiveData<Long> = todaySessions.map { sessions ->
        sessions.sumOf { session ->
            val end = session.endTime ?: System.currentTimeMillis()
            (end - session.startTime).coerceAtLeast(0L)
        }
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
