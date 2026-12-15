package com.batterytracker.ui.home

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.map
import androidx.lifecycle.viewModelScope
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.utils.BatteryUtils
import kotlinx.coroutines.launch

class HomeViewModel(private val repository: ChargeRepository) : ViewModel() {

    val todaySessions: LiveData<List<ChargeSession>> =
        repository.getSessionsForDate(BatteryUtils.todayDateString()).asLiveData()

    val todayCount: LiveData<Int> =
        repository.getCountForDate(BatteryUtils.todayDateString()).asLiveData()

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
