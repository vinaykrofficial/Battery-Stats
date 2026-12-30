package com.batterytracker.data.repository

import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatterySessionSanitizerTest {

    @Test
    fun corrupted24HourDropSessionWithoutValidTelemetryIsDeleted() {
        val start = 1_765_945_560_000L // Thu 17 Dec 09:56
        val end = start + (24L * 3600_000L + 51L * 60_000L) // 24h 51m later
        val orphan = ChargeSession(
            id = 1L,
            startTime = start,
            endTime = end,
            startPercent = 100,
            endPercent = 15,
            date = "2026-12-17",
            chargeType = "AC"
        )

        val decision = BatterySessionReconciler.evaluateSessionIntegrity(orphan, emptyList(), end + 60_000L)
        assertTrue(decision is BatterySessionReconciler.SanitizeDecision.Delete)
    }

    @Test
    fun orphanedMultiDaySessionIsRepairedToLastGoodTelemetryWhenPresent() {
        val start = 1_766_100_000_000L // Sat 19 Dec
        val end = start + (11L * 24L * 3600_000L) // Closed 11 days later
        val orphan = ChargeSession(
            id = 2L,
            startTime = start,
            endTime = end,
            startPercent = 22,
            endPercent = 84,
            date = "2026-12-19",
            chargeType = "AC"
        )
        val telemetry = listOf(
            ChargeTelemetryPoint(1L, 2L, "2026-12-19", start + 15L * 60_000L, 45, 3000, 4200, 12.6f, 34f, "USB PD"),
            ChargeTelemetryPoint(2L, 2L, "2026-12-19", start + 48L * 60_000L, 96, 1200, 4420, 5.3f, 35f, "USB PD")
        )

        val decision = BatterySessionReconciler.evaluateSessionIntegrity(orphan, telemetry, end + 60_000L)
        assertTrue(decision is BatterySessionReconciler.SanitizeDecision.Repair)
        val repaired = decision as BatterySessionReconciler.SanitizeDecision.Repair
        assertEquals(start + 48L * 60_000L, repaired.fixedEndTime)
        assertEquals(96, repaired.fixedEndPercent)
    }

    @Test
    fun normalOvernightAndFastChargesRemainUntouched() {
        val start = 1_767_000_000_000L
        val overnight = ChargeSession(
            id = 3L,
            startTime = start,
            endTime = start + 7L * 3600_000L,
            startPercent = 18,
            endPercent = 100,
            date = "2026-12-29",
            chargeType = "AC"
        )
        val fast = ChargeSession(
            id = 4L,
            startTime = start + 1000L,
            endTime = start + 47L * 60_000L,
            startPercent = 15,
            endPercent = 100,
            date = "2026-12-18",
            chargeType = "AC"
        )

        assertEquals(
            BatterySessionReconciler.SanitizeDecision.Keep,
            BatterySessionReconciler.evaluateSessionIntegrity(overnight, emptyList(), start + 8L * 3600_000L)
        )
        assertEquals(
            BatterySessionReconciler.SanitizeDecision.Keep,
            BatterySessionReconciler.evaluateSessionIntegrity(fast, emptyList(), start + 8L * 3600_000L)
        )
    }
}
