package com.batterytracker.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.DailyCareRecord
import java.io.File
import kotlin.math.roundToInt

data class BatteryHealthSummary(
    val designCapacityMah: Float,
    val measuredCapacityMah: Float,
    val healthPercent: Int?,
    val healthSourceNote: String,
    val cycleCount: Int,
    val isHardwareCycleCount: Boolean,
    val careScore: Int?,
    val careScoreNote: String
)

/**
 * Computes real battery health from Android's charge counter / PowerProfile / kernel files,
 * hardware cycle count (API 34+ EXTRA_CYCLE_COUNT with tracked fallback), and a 0–100 Battery Care Score.
 */
object BatteryHealthEngine {

    private val SYSFS_CHARGE_FULL = listOf(
        "/sys/class/power_supply/battery/charge_full",
        "/sys/class/power_supply/bms/charge_full"
    )
    private val SYSFS_CHARGE_DESIGN = listOf(
        "/sys/class/power_supply/battery/charge_full_design",
        "/sys/class/power_supply/bms/charge_full_design"
    )

    @SuppressLint("PrivateApi")
    fun readDesignCapacityMah(context: Context): Float {
        runCatching {
            val clazz = Class.forName("com.android.internal.os.PowerProfile")
            val instance = clazz.getConstructor(Context::class.java).newInstance(context)
            val method = clazz.getMethod("getAveragePower", String::class.java)
            val mah = (method.invoke(instance, "battery.capacity") as? Double)?.toFloat() ?: 0f
            if (mah in 500f..15_000f) return mah
        }

        readSysfsMicroAhAsMah(SYSFS_CHARGE_DESIGN)?.let { return it }
        return 0f
    }

    fun readChargeCounterUah(context: Context): Long {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val uah = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        return if (uah > 0L && uah != Long.MIN_VALUE) uah else 0L
    }

    fun updateCalibrationIfEligible(context: Context, percent: Int, chargeCounterUah: Long) {
        if (chargeCounterUah <= 0L || percent < 95) return
        val estimatedFullMah = (chargeCounterUah / 1000f) / (percent / 100f)
        if (estimatedFullMah in 800f..12_000f) {
            BatteryMonitorPrefs.recordCalibratedCapacitySample(context, estimatedFullMah)
        }
    }

    fun readHardwareCycleCount(context: Context, intent: Intent? = null): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val batteryIntent = intent ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val cycles = batteryIntent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
            if (cycles >= 0) return cycles
        }
        return -1
    }

    fun buildHealthSummary(
        context: Context,
        sessions: List<ChargeSession>,
        careRecords: List<DailyCareRecord>,
        intent: Intent? = null
    ): BatteryHealthSummary {
        val designMah = readDesignCapacityMah(context)
        val sysfsFullMah = readSysfsMicroAhAsMah(SYSFS_CHARGE_FULL) ?: 0f
        val calibratedMah = BatteryMonitorPrefs.getCalibratedFullMah(context)
        val livePercent = BatteryUtils.getCurrentBatteryPercent(context)
        val liveCounter = readChargeCounterUah(context)
        updateCalibrationIfEligible(context, livePercent, liveCounter)

        val refreshedCalibrated = BatteryMonitorPrefs.getCalibratedFullMah(context)
        val measuredMah = when {
            sysfsFullMah in 800f..12_000f -> sysfsFullMah
            refreshedCalibrated in 800f..12_000f -> refreshedCalibrated
            else -> calibratedMah
        }

        val healthPct = if (designMah > 0f && measuredMah > 0f) {
            ((measuredMah / designMah) * 100f).roundToInt().coerceIn(20, 100)
        } else {
            null
        }

        val sourceNote = when {
            sysfsFullMah > 0f && designMah > 0f ->
                "${measuredMah.roundToInt()} / ${designMah.roundToInt()} mAh • Direct kernel full capacity"
            measuredMah > 0f && designMah > 0f ->
                "${measuredMah.roundToInt()} / ${designMah.roundToInt()} mAh • Charge counter at high % (${BatteryMonitorPrefs.getCalibratedSampleCount(context)} samples)"
            designMah > 0f ->
                "Design ${designMah.roundToInt()} mAh • Charge past 95% once to measure real health"
            else ->
                "Charge past 95% to calibrate measured capacity"
        }

        val hwCycles = readHardwareCycleCount(context, intent)
        val trackedCycles = estimateTrackedCycles(sessions)
        val finalCycles = if (hwCycles >= 0) hwCycles else trackedCycles

        val scoreResult = computeCareScore(sessions, careRecords)

        return BatteryHealthSummary(
            designCapacityMah = designMah,
            measuredCapacityMah = measuredMah,
            healthPercent = healthPct,
            healthSourceNote = sourceNote,
            cycleCount = finalCycles,
            isHardwareCycleCount = hwCycles >= 0,
            careScore = scoreResult.first,
            careScoreNote = scoreResult.second
        )
    }

    fun estimateTrackedCycles(sessions: List<ChargeSession>): Int {
        val totalGain = sessions.sumOf { s ->
            val end = s.endPercent ?: s.startPercent
            (end - s.startPercent).coerceAtLeast(0)
        }
        return totalGain / 100
    }

    /**
     * Pure deterministic 0–100 score evaluating charging gentleness over recent sessions & care logs:
     * penalizes extended time plugged at 100%, deep drops below 15%, and high peak heat (>38 °C).
     */
    fun computeCareScore(
        sessions: List<ChargeSession>,
        careRecords: List<DailyCareRecord>
    ): Pair<Int?, String> {
        val completedOrActive = sessions.size
        if (completedOrActive < 3) {
            return null to "Needs at least 3 logged charges (you have $completedOrActive). Keep Battery Monitor on."
        }

        var score = 100f
        if (careRecords.isNotEmpty()) {
            val avgMinutesAt100 = careRecords.map { it.timeAt100Ms / 60_000f }.average().toFloat()
            val timePenalty = (avgMinutesAt100 / 8f).coerceAtMost(30f)
            score -= timePenalty

            val lowEvents = careRecords.count { it.minPercentSeen in 1..15 }
            score -= (lowEvents * 4f).coerceAtMost(20f)

            val peakTemp = careRecords.maxOfOrNull { it.maxTempC } ?: 0f
            if (peakTemp > 38f) {
                score -= ((peakTemp - 38f) * 3f).coerceAtMost(25f)
            }
        }

        val fullTopups = sessions.count { (it.endPercent ?: it.startPercent) >= 98 }
        val fullRatio = fullTopups.toFloat() / sessions.size.coerceAtLeast(1)
        if (fullRatio > 0.7f) {
            score -= ((fullRatio - 0.7f) * 20f).coerceAtMost(10f)
        }

        val finalScore = score.roundToInt().coerceIn(25, 100)
        val note = when {
            finalScore >= 85 -> "Healthy habits • Low heat and minimal trickle wear ($completedOrActive charges scored)"
            finalScore >= 65 -> "Good • Unplugging near 80–90% will reduce 100% wear ($completedOrActive charges scored)"
            else -> "Fair • High time at 100% or heat detected ($completedOrActive charges scored)"
        }
        return finalScore to note
    }

    private fun readSysfsMicroAhAsMah(paths: List<String>): Float? {
        for (path in paths) {
            val text = runCatching { File(path).takeIf { it.canRead() }?.readText()?.trim() }.getOrNull()
                ?: continue
            val raw = text.toLongOrNull() ?: continue
            val mah = if (raw > 50_000L) raw / 1000f else raw.toFloat()
            if (mah in 500f..15_000f) return mah
        }
        return null
    }
}
