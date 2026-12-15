package com.batterytracker.ui.calendar

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.switchMap
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.repository.ChargeRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.YearMonth
import java.time.format.DateTimeFormatter

class CalendarViewModel(private val repository: ChargeRepository) : ViewModel() {

    private val monthFormatter = DateTimeFormatter.ofPattern("yyyy-MM")

    private val _visibleMonth = MutableLiveData(YearMonth.now())
    val visibleMonth: LiveData<YearMonth> = _visibleMonth

    val datesWithSessions: LiveData<Set<String>> =
        repository.getDatesWithSessions().map { it.toSet() }.asLiveData()

    val monthSessions: LiveData<List<ChargeSession>> = _visibleMonth.switchMap { month ->
        repository.getSessionsForMonth(month.format(monthFormatter)).asLiveData()
    }

    fun setVisibleMonth(month: YearMonth) {
        if (_visibleMonth.value != month) {
            _visibleMonth.value = month
        }
    }

    fun getSessionsForDate(date: String): Flow<List<ChargeSession>> =
        repository.getSessionsForDate(date)
}

class CalendarViewModelFactory(private val repository: ChargeRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(CalendarViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return CalendarViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
