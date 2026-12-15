package com.batterytracker.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryUtilsTest {

    @Test
    fun formatDuration_underOneMinute() {
        assertEquals("<1m", BatteryUtils.formatDuration(1000L, 31_000L))
    }

    @Test
    fun formatDuration_minutesOnly() {
        assertEquals("45m", BatteryUtils.formatDuration(0L, 45L * 60_000L))
    }

    @Test
    fun formatDuration_hoursAndMinutes() {
        val ms = (2L * 60L + 15L) * 60_000L
        assertEquals("2h 15m", BatteryUtils.formatDuration(0L, ms))
    }

    @Test
    fun formatDuration_negativeClamped() {
        assertEquals("<1m", BatteryUtils.formatDuration(5000L, 1000L))
    }

    @Test
    fun formatDateNice_formatsValidDate() {
        val formatted = BatteryUtils.formatDateNice("2026-11-04")
        assertTrue(formatted.contains("2026"))
        assertTrue(formatted.contains("Nov"))
    }

    @Test
    fun dayLabel_formatsShortDay() {
        val label = BatteryUtils.dayLabel("2026-11-04")
        assertTrue(label.isNotBlank())
    }
}
