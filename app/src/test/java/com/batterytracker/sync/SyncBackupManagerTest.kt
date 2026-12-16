package com.batterytracker.sync

import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncBackupManagerTest {

    @Test
    fun serializeAndParseBackup_roundTripsSessionsAndTelemetry() {
        val sessions = listOf(
            ChargeSession(1L, 1000L, 5000L, 25, 85, "2026-12-16", "AC"),
            ChargeSession(2L, 8000L, null, 40, null, "2026-12-16", "USB")
        )
        val telemetry = listOf(
            ChargeTelemetryPoint(10L, 1L, "2026-12-16", 1500L, 25, 2400, 4150, 9.96f, 32.5f, "Quick Charge 3.0")
        )

        val json = SyncBackupManager.serializeBackupJson(sessions, telemetry, 9999L)
        val parsed = SyncBackupManager.parseBackupJson(json)

        assertEquals(9999L, parsed.exportedAt)
        assertEquals(2, parsed.sessions.size)
        assertEquals(85, parsed.sessions[0].endPercent)
        assertEquals(null, parsed.sessions[1].endTime)
        assertEquals(1, parsed.telemetryPoints.size)
        assertEquals("Quick Charge 3.0", parsed.telemetryPoints[0].detectedProtocol)
    }
}
