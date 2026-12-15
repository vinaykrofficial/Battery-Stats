package com.batterytracker.ui.graph

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.switchMap
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.utils.BatteryUtils
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

data class GraphUiState(
    val days: Int,
    val dateList: List<String>,
    val dailyCounts: List<Pair<String, Int>>,
    val sessions: List<ChargeSession>
)

data class CurveUiState(
    val date: String,
    val sessionsForDate: List<ChargeSession>,
    val rawPoints: List<ChargeTelemetryPoint>,
    val aggregatedPoints: List<ChargeTelemetryPoint>
)

class GraphViewModel(private val repository: ChargeRepository) : ViewModel() {

    private val _selectedRange = MutableLiveData(7)
    val selectedRange: LiveData<Int> = _selectedRange

    private val _curveQuery = MutableLiveData(BatteryUtils.todayDateString() to null as Long?)

    val graphState: LiveData<GraphUiState> = _selectedRange.switchMap { days ->
        val endDate = BatteryUtils.todayDateString()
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

    val curveState: LiveData<CurveUiState> = _curveQuery.switchMap { (date, sessionId) ->
        val sessionsFlow = repository.getSessionsForDate(date)
        val telemetryFlow = if (sessionId != null) {
            repository.getTelemetryForSession(sessionId)
        } else {
            repository.getTelemetryForDate(date)
        }
        combine(sessionsFlow, telemetryFlow) { sessions, points ->
            CurveUiState(
                date = date,
                sessionsForDate = sessions,
                rawPoints = points,
                aggregatedPoints = aggregateTelemetryByPercent(points)
            )
        }.asLiveData()
    }

    fun setRange(days: Int) {
        if (_selectedRange.value != days) {
            _selectedRange.value = days
        }
    }

    fun setCurveFilter(date: String, sessionId: Long?) {
        val next = date to sessionId
        if (_curveQuery.value != next) {
            _curveQuery.value = next
        }
    }

    companion object {
        fun aggregateTelemetryByPercent(points: List<ChargeTelemetryPoint>): List<ChargeTelemetryPoint> {
            if (points.isEmpty()) return emptyList()
            return points
                .groupBy { it.batteryPercent.coerceIn(0, 100) }
                .toSortedMap()
                .map { (pct, group) ->
                    val latest = group.maxByOrNull { it.timestamp }!!
                    val avgCurrent = group.map { it.currentMa }.average().toInt()
                    val avgVoltage = group.map { it.voltageMv }.average().toInt()
                    val avgPower = group.map { it.powerWatts.toDouble() }.average().toFloat()
                    val avgTemp = group.map { it.temperatureC.toDouble() }.average().toFloat()
                    latest.copy(
                        batteryPercent = pct,
                        currentMa = avgCurrent,
                        voltageMv = avgVoltage,
                        powerWatts = avgPower,
                        temperatureC = avgTemp
                    )
                }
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
