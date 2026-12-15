package com.batterytracker.utils

import android.os.BatteryManager
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.ui.graph.GraphViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingTechDetectorTest {

    @Test
    fun detectActiveProtocol_recognizesSuperVoocOnOnePlus() {
        val result = ChargingTechDetector.detectActiveProtocol(
            isCharging = true,
            pluggedType = BatteryManager.BATTERY_PLUGGED_AC,
            manufacturer = "OnePlus",
            brand = "OnePlus",
            socModel = "SM8550",
            hardware = "qcom",
            powerWatts = 45.0f,
            currentMa = 5200
        )
        assertEquals("supervooc", result.protocolKey)
        assertTrue(result.protocolName.contains("SuperVOOC"))
    }

    @Test
    fun detectActiveProtocol_recognizesQuickCharge3OnQualcomm() {
        val result = ChargingTechDetector.detectActiveProtocol(
            isCharging = true,
            pluggedType = BatteryManager.BATTERY_PLUGGED_AC,
            manufacturer = "Nothing",
            brand = "Nothing",
            socModel = "SM7325",
            hardware = "qcom",
            powerWatts = 18.5f,
            currentMa = 2600
        )
        assertEquals("qc_3", result.protocolKey)
        assertTrue(result.protocolName.contains("Quick Charge 3.0"))
    }

    @Test
    fun detectActiveProtocol_recognizesQuickCharge2On9VNegotiation() {
        val result = ChargingTechDetector.detectActiveProtocol(
            isCharging = true,
            pluggedType = BatteryManager.BATTERY_PLUGGED_AC,
            manufacturer = "Generic",
            brand = "Generic",
            socModel = "SDM660",
            hardware = "qcom",
            powerWatts = 14.0f,
            currentMa = 1800,
            negotiatedMaxVoltageMv = 9000
        )
        assertEquals("qc_2", result.protocolKey)
        assertTrue(result.protocolName.contains("Quick Charge 2.0"))
    }

    @Test
    fun detectActiveProtocol_recognizesQiWireless() {
        val result = ChargingTechDetector.detectActiveProtocol(
            isCharging = true,
            pluggedType = BatteryManager.BATTERY_PLUGGED_WIRELESS,
            manufacturer = "Samsung",
            brand = "samsung",
            socModel = "SM8650",
            hardware = "qcom",
            powerWatts = 15.0f,
            currentMa = 1700
        )
        assertEquals("qi_fast", result.protocolKey)
    }

    @Test
    fun getSupportedTechnologies_marksActiveProtocol() {
        val list = ChargingTechDetector.getSupportedTechnologies(
            manufacturer = "Xiaomi",
            brand = "xiaomi",
            model = "23049PCD8G",
            socModel = "SM7475",
            hardware = "qcom",
            activeProtocolKey = "qc_3"
        )
        assertTrue(list.any { it.key == "mi_turbo" })
        assertTrue(list.any { it.key == "qc_3" && it.isActive })
    }

    @Test
    fun aggregateTelemetryByPercent_sortsAndAveragesDuplicates() {
        val points = listOf(
            ChargeTelemetryPoint(1, 10, "2026-12-15", 200L, 50, 3000, 4300, 12.9f, 34f, "QC 3.0"),
            ChargeTelemetryPoint(2, 10, "2026-12-15", 100L, 20, 4000, 4100, 16.4f, 32f, "QC 3.0"),
            ChargeTelemetryPoint(3, 10, "2026-12-15", 300L, 50, 2800, 4340, 12.1f, 35f, "QC 3.0")
        )
        val aggregated = GraphViewModel.aggregateTelemetryByPercent(points)
        assertEquals(2, aggregated.size)
        assertEquals(20, aggregated[0].batteryPercent)
        assertEquals(50, aggregated[1].batteryPercent)
        assertEquals(2900, aggregated[1].currentMa)
        assertEquals(4320, aggregated[1].voltageMv)
    }
}
