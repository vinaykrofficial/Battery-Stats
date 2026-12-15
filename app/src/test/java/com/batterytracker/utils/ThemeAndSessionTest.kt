package com.batterytracker.utils

import com.batterytracker.data.db.ChargeSession
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeAndSessionTest {

    @Test
    fun themeBaseMode_parsesAllKeysAndDefaultsToSystem() {
        assertEquals(ThemeBaseMode.SYSTEM, ThemeBaseMode.fromKey("system"))
        assertEquals(ThemeBaseMode.LIGHT, ThemeBaseMode.fromKey("light"))
        assertEquals(ThemeBaseMode.DARK, ThemeBaseMode.fromKey("dark"))
        assertEquals(ThemeBaseMode.SYSTEM, ThemeBaseMode.fromKey(null))
        assertEquals(ThemeBaseMode.SYSTEM, ThemeBaseMode.fromKey("unknown"))
    }

    @Test
    fun chargeSession_defaultsAndGainCalculation() {
        val session = ChargeSession(
            id = 1L,
            startTime = 1_000_000L,
            endTime = 4_600_000L,
            startPercent = 25,
            endPercent = 85,
            date = "2026-12-15"
        )
        assertEquals("AC", session.chargeType)
        val gain = (session.endPercent ?: session.startPercent) - session.startPercent
        assertEquals(60, gain)
    }
}
