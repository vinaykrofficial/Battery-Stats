package com.batterytracker.ui.graph

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.switchMap
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.utils.BatteryUtils
import kotlinx.coroutines.flow.map

data class GraphUiState(
    val days: Int,
    val dateList: List<String>,
    val dailyCounts: List<Pair<String, Int>>,
    val sessions: List<ChargeSession>
)

class GraphViewModel(private val repository: ChargeRepository) : ViewModel() {

    private val _selectedRange = MutableLiveData(7)
    val selectedRange: LiveData<Int> = _selectedRange

    val graphState: LiveData<GraphUiState> = _selectedRange.switchMap { days ->
        val endDate = BatteryUtils.todayDateString()
        // Query 1 extra day before startDate so overnight sessions crossing midnight appear on startDate
        val queryStartDate = BatteryUtils.dateMinusDays(days)
        val dateList = (days - 1 downTo 0).map { offset -> BatteryUtils.dateMinusDays(offset) }

        repository.getSessionsInRange(queryStartDate, endDate).map { allSessions ->
            val countsByDate = allSessions.groupBy { it.date }.mapValues { it.value.size }
            val dailyCounts = dateList.map { date -> date to (countsByDate[date] ?: 0) }
            GraphUiState(
                days = days,
                dateList = dateList,
                dailyCounts = dailyCounts,
                sessions = allSessions
            )
        }.asLiveData()
    }

    fun setRange(days: Int) {
        if (_selectedRange.value != days) {
            _selectedRange.value = days
        }
    }
}

class GraphViewModelFactory(private val repository: ChargeRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(GraphViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return GraphViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
