package com.batterytracker.ui.home

import com.batterytracker.data.db.ChargeSession
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeViewModelStatsTest {

    @Test
    fun overnightSessionCountsAndAddsGainOnlyOnStartDate() {
        val sessions = listOf(
            ChargeSession(1L, 86_000_000L, 90_000_000L, 40, 80, "2026-12-29", "AC")
        )

        assertEquals(1, HomeViewModel.computeTodayCount(sessions, "2026-12-29"))
        assertEquals(0, HomeViewModel.computeTodayCount(sessions, "2026-12-30"))
        assertEquals(40, HomeViewModel.computeTodayPercentAdded(sessions, "2026-12-29"))
        assertEquals(0, HomeViewModel.computeTodayPercentAdded(sessions, "2026-12-30"))
    }

    @Test
    fun durationIsClippedToSelectedDay() {
        val sessions = listOf(
            ChargeSession(1L, 80L, 130L, 40, 80, "2026-12-29", "AC")
        )

        // dayEndMs is an exclusive boundary: [100, 120) contains 20 ms.
        assertEquals(
            20L,
            HomeViewModel.computeTodayDurationMs(sessions, 100L, 120L, 130L)
        )
    }

    @Test
    fun activeSessionDurationStopsAtNowAndDayEnd() {
        val sessions = listOf(
            ChargeSession(1L, 90L, null, 50, null, "2026-12-29", "USB")
        )

        assertEquals(
            10L,
            HomeViewModel.computeTodayDurationMs(sessions, 100L, 119L, 110L)
        )
    }
}
