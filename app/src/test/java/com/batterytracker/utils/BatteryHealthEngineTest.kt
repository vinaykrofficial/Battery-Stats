package com.batterytracker.utils

import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryHealthEngineTest {

    @Test
    fun careScoreRequiresAtLeastThreeLoggedCharges() {
        val twoCharges = listOf(
            ChargeSession(1L, 1000L, 2000L, 30, 80, "2026-12-29", "AC"),
            ChargeSession(2L, 3000L, 4000L, 40, 85, "2026-12-30", "AC")
        )
        val (score, note) = BatteryHealthEngine.computeCareScore(twoCharges, emptyList())
        assertNull(score)
        assertTrue(note.contains("you have 2"))
    }

    @Test
    fun careScorePenalizesLongTimeAt100AndLowDropsAndHeat() {
        val gentleCharges = listOf(
            ChargeSession(1L, 1000L, 2000L, 30, 80, "2026-12-28", "AC"),
            ChargeSession(2L, 3000L, 4000L, 35, 85, "2026-12-29", "AC"),
            ChargeSession(3L, 5000L, 6000L, 25, 82, "2026-12-30", "AC")
        )
        val gentleCare = listOf(DailyCareRecord("2026-12-30", timeAt100Ms = 5L * 60_000L, minPercentSeen = 25, maxTempC = 33f))
        val (highScore, _) = BatteryHealthEngine.computeCareScore(gentleCharges, gentleCare)
        assertNotNull(highScore)
        assertTrue(highScore!! >= 90)

        val harshCare = listOf(DailyCareRecord("2026-12-30", timeAt100Ms = 215L * 60_000L, minPercentSeen = 8, maxTempC = 44f))
        val (lowerScore, _) = BatteryHealthEngine.computeCareScore(gentleCharges, harshCare)
        assertNotNull(lowerScore)
        assertTrue(lowerScore!! < highScore)
    }

    @Test
    fun computeDrainSummaryCalculatesDeepSleepAndRatesAccurately() {
        val start = 1_700_000_000_000L
        val session = DischargeSession(
            id = 1L,
            startTime = start,
            endTime = start + 3L * 3_600_000L + 41L * 60_000L, // 3h 41m
            startPercent = 100,
            endPercent = 86,
            startChargeUah = 0L,
            endChargeUah = 0L,
            screenOnMs = 1L * 3_600_000L + 37L * 60_000L, // 1h 37m
            screenOffMs = 2L * 3_600_000L + 4L * 60_000L, // 2h 4m
            deepSleepMs = 90L * 60_000L, // ~72%
            fromFull = true,
            date = "2026-12-30"
        )

        val summary = UsageAndNetworkStatsHelper.computeDrainSummary(
            session = session,
            currentPercent = 86,
            currentChargeUah = 0L,
            nominalCapacityMah = 5000f,
            osScreenOnMs = null
        )

        assertEquals(14, summary.batteryUsedPercent)
        assertEquals(700, summary.batteryUsedMah)
        assertTrue(summary.deepSleepPercentOfOff in 70..75)
        assertTrue(summary.drainScreenOnPctPerHr > 7f)
        assertTrue(summary.projectedScreenOnPerFullChargeMs > 10L * 3_600_000L)
        assertEquals("2.5 GB", UsageAndNetworkStatsHelper.formatBytes(2_500_000_000L))
    }
}
