package com.batterytracker.ui.graph

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.switchMap
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.data.db.DischargeSession
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.utils.BatteryUtils
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

data class GraphUiState(
    val days: Int,
    val dateList: List<String>,
    val dailyStats: List<DailyRechargeChartView.DailyBarStat>,
    val sessions: List<ChargeSession>
)

data class CurveUiState(
    val date: String,
    val sessionsForDate: List<ChargeSession>,
    val rawPoints: List<ChargeTelemetryPoint>,
    val aggregatedPoints: List<ChargeTelemetryPoint>
)

data class UsageAndHealthUiState(
    val activeDischarge: DischargeSession?,
    val activeSamples: List<DischargeSample>,
    val recentDischarges: List<DischargeSession>,
    val fullDischarges: List<DischargeSession>,
    val careDates7: List<String>,
    val careRecords14: List<DailyCareRecord>,
    val allSessions: List<ChargeSession>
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
            val dailyStats = computeDailyStats(dateList, allSessions, days, endDate)
            GraphUiState(
                days = days,
                dateList = dateList,
                dailyStats = dailyStats,
                sessions = allSessions
            )
        }.asLiveData()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val activeDischargeSamples = repository.observeActiveDischargeSession().flatMapLatest { d ->
        if (d == null) flowOf(emptyList()) else repository.observeSamplesForDischarge(d.id)
    }

    val usageAndHealthState: LiveData<UsageAndHealthUiState> = combine(
        repository.observeActiveDischargeSession(),
        activeDischargeSamples,
        repository.observeRecentDischarges(30),
        repository.observeFullDischarges(15),
        repository.observeCareRecordsInRange(BatteryUtils.dateMinusDays(14), BatteryUtils.todayDateString()),
        repository.getAllSessions()
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        UsageAndHealthUiState(
            activeDischarge = values[0] as DischargeSession?,
            activeSamples = values[1] as List<DischargeSample>,
            recentDischarges = values[2] as List<DischargeSession>,
            fullDischarges = values[3] as List<DischargeSession>,
            careDates7 = (6 downTo 0).map { offset -> BatteryUtils.dateMinusDays(offset) },
            careRecords14 = values[4] as List<DailyCareRecord>,
            allSessions = values[5] as List<ChargeSession>
        )
    }.asLiveData()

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
        fun computeDailyStats(
            dateList: List<String>,
            sessions: List<ChargeSession>,
            days: Int,
            todayDate: String,
            nowMs: Long = System.currentTimeMillis()
        ): List<DailyRechargeChartView.DailyBarStat> {
            val grouped = sessions.groupBy { it.date }
            return dateList.map { date ->
                val daySessions = grouped[date].orEmpty()
                val totalGain = daySessions.sumOf { s ->
                    val end = s.endPercent ?: s.startPercent
                    (end - s.startPercent).coerceAtLeast(0)
                }
                val totalDurationMs = daySessions.sumOf { s ->
                    val endT = s.endTime ?: nowMs
                    (endT - s.startTime).coerceAtLeast(0L)
                }
                val shortLabel = if (days <= 7) {
                    BatteryUtils.dayLabel(date)
                } else {
                    BatteryUtils.shortDayAndDateLabel(date)
                }
                DailyRechargeChartView.DailyBarStat(
                    date = date,
                    shortLabel = shortLabel,
                    count = daySessions.size,
                    totalGainPercent = totalGain,
                    totalDurationMs = totalDurationMs,
                    isToday = (date == todayDate)
                )
            }
        }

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
