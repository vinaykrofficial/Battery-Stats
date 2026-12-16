package com.batterytracker.ui.graph

import com.batterytracker.data.db.ChargeSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphViewModelTest {

    @Test
    fun computeDailyStatsAggregatesCountsGainsAndDurationPerDay() {
        val dates = listOf("2026-12-14", "2026-12-15", "2026-12-16")
        val sessions = listOf(
            ChargeSession(
                id = 1L,
                startTime = 1_000_000L,
                endTime = 2_800_000L, // 30m
                startPercent = 20,
                endPercent = 65,
                date = "2026-12-15",
                chargeType = "AC"
            ),
            ChargeSession(
                id = 2L,
                startTime = 3_000_000L,
                endTime = 4_200_000L, // 20m
                startPercent = 40,
                endPercent = 82,
                date = "2026-12-15",
                chargeType = "USB"
            ),
            ChargeSession(
                id = 3L,
                startTime = 5_000_000L,
                endTime = null,
                startPercent = 50,
                endPercent = null,
                date = "2026-12-16",
                chargeType = "AC"
            )
        )

        val stats = GraphViewModel.computeDailyStats(
            dateList = dates,
            sessions = sessions,
            days = 7,
            todayDate = "2026-12-16",
            nowMs = 5_600_000L // 10m ongoing
        )

        assertEquals(3, stats.size)
        assertEquals(0, stats[0].count)
        assertFalse(stats[0].isToday)

        assertEquals(2, stats[1].count)
        assertEquals(87, stats[1].totalGainPercent)
        assertEquals(3_000_000L, stats[1].totalDurationMs)

        assertEquals(1, stats[2].count)
        assertEquals(0, stats[2].totalGainPercent)
        assertEquals(600_000L, stats[2].totalDurationMs)
        assertTrue(stats[2].isToday)
    }

    @Test
    fun niceYMaxRoundsCleanlyToMultiplesForIntegerGrid() {
        assertEquals(2, DailyRechargeChartView.calculateNiceYMax(0))
        assertEquals(2, DailyRechargeChartView.calculateNiceYMax(2))
        assertEquals(3, DailyRechargeChartView.calculateNiceYMax(3))
        assertEquals(6, DailyRechargeChartView.calculateNiceYMax(4))
        assertEquals(6, DailyRechargeChartView.calculateNiceYMax(6))
        assertEquals(9, DailyRechargeChartView.calculateNiceYMax(7))
    }
}
