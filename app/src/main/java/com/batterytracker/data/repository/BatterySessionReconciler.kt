package com.batterytracker.data.repository

import android.content.Context
import android.os.PowerManager
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.data.db.DischargeSession
import com.batterytracker.utils.BatteryHealthEngine
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ChargingTechDetector
import com.batterytracker.utils.ThemeManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single transactional coordinator that guarantees ChargeSession and DischargeSession rows are
 * persisted immediately by receivers, watchdogs, and services without race conditions or losses.
 */
object BatterySessionReconciler {

    private val mutex = Mutex()

    private fun repo(context: Context): ChargeRepository {
        val db = ChargeDatabase.getInstance(context.applicationContext)
        return ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao(), db.batteryUsageDao())
    }

    suspend fun ensureChargingSessionStarted(
        context: Context,
        forceNew: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): ChargeSession = mutex.withLock {
        val repository = repo(context)
        val telemetry = ChargingTechDetector.readLiveTelemetry(context)
        val pct = telemetry.batteryPercent
        val chargeType = telemetry.plugLabel.takeIf { it != "Battery" } ?: "AC"
        val date = BatteryUtils.dateStringFromEpoch(nowMs)

        // Close any active discharge session cleanly on plug-in
        val activeDischarge = repository.getActiveDischargeSession()
        if (activeDischarge != null) {
            val endUah = BatteryHealthEngine.readChargeCounterUah(context)
            repository.updateDischarge(
                activeDischarge.copy(
                    endTime = nowMs,
                    endPercent = pct,
                    endChargeUah = endUah
                )
            )
            repository.insertDischargeSample(
                DischargeSample(
                    dischargeSessionId = activeDischarge.id,
                    timestamp = nowMs,
                    batteryPercent = pct,
                    isScreenOn = isScreenInteractive(context)
                )
            )
        }

        val activeList = repository.getAllActiveSessions()
        if (!forceNew && activeList.isNotEmpty()) {
            val primary = activeList.last()
            if (activeList.size > 1) {
                activeList.dropLast(1).forEach { stale ->
                    repository.update(stale.copy(endTime = nowMs - 1, endPercent = pct))
                }
            }
            return@withLock primary
        }

        activeList.forEach { stale ->
            repository.update(stale.copy(endTime = nowMs - 1, endPercent = pct))
        }

        val newSession = ChargeSession(
            startTime = nowMs,
            startPercent = pct,
            date = date,
            chargeType = chargeType
        )
        val id = repository.insert(newSession)
        val protocol = ChargingTechDetector.detectActiveProtocol(telemetry).protocolName
        repository.insertTelemetry(
            ChargeTelemetryPoint(
                sessionId = id,
                date = date,
                timestamp = nowMs,
                batteryPercent = pct,
                currentMa = telemetry.currentMa,
                voltageMv = telemetry.voltageMv,
                powerWatts = telemetry.powerWatts,
                temperatureC = telemetry.temperatureC,
                detectedProtocol = protocol
            )
        )
        BatteryHealthEngine.updateCalibrationIfEligible(
            context,
            pct,
            BatteryHealthEngine.readChargeCounterUah(context)
        )
        updateCareRecordSnapshot(repository, date, pct, telemetry.temperatureC, 0L)
        return@withLock newSession.copy(id = id)
    }

    suspend fun finalizeChargingAndStartDischarge(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ) = mutex.withLock {
        val repository = repo(context)
        val telemetry = ChargingTechDetector.readLiveTelemetry(context)
        val pct = telemetry.batteryPercent
        val protocol = ChargingTechDetector.detectActiveProtocol(telemetry).protocolName
        val counterUah = BatteryHealthEngine.readChargeCounterUah(context)

        BatteryHealthEngine.updateCalibrationIfEligible(context, pct, counterUah)

        val activeCharges = repository.getAllActiveSessions()
        activeCharges.forEach { active ->
            repository.insertTelemetry(
                ChargeTelemetryPoint(
                    sessionId = active.id,
                    date = active.date,
                    timestamp = nowMs,
                    batteryPercent = pct,
                    currentMa = telemetry.currentMa,
                    voltageMv = telemetry.voltageMv,
                    powerWatts = telemetry.powerWatts,
                    temperatureC = telemetry.temperatureC,
                    detectedProtocol = protocol
                )
            )
            repository.update(
                active.copy(
                    endTime = nowMs,
                    endPercent = pct
                )
            )
        }

        if (repository.getActiveDischargeSession() == null) {
            val date = BatteryUtils.dateStringFromEpoch(nowMs)
            val dischargeId = repository.insertDischarge(
                DischargeSession(
                    startTime = nowMs,
                    startPercent = pct,
                    startChargeUah = counterUah,
                    fromFull = pct >= 98,
                    date = date
                )
            )
            repository.insertDischargeSample(
                DischargeSample(
                    dischargeSessionId = dischargeId,
                    timestamp = nowMs,
                    batteryPercent = pct,
                    isScreenOn = isScreenInteractive(context)
                )
            )
        }
    }

    suspend fun reconcileCurrentPowerState(context: Context) {
        if (!ThemeManager.isAutoTrackEnabled(context)) return
        val isCharging = BatteryUtils.isCharging(context)
        val repository = repo(context)
        val now = System.currentTimeMillis()
        if (isCharging) {
            val active = repository.getActiveSession()
            if (active == null) {
                ensureChargingSessionStarted(context, forceNew = false, nowMs = now)
            }
        } else {
            val activeCharge = repository.getActiveSession()
            val activeDischarge = repository.getActiveDischargeSession()
            if (activeCharge != null || activeDischarge == null) {
                finalizeChargingAndStartDischarge(context, nowMs = now)
            }
        }
    }

    suspend fun updateCareRecordSnapshot(
        repository: ChargeRepository,
        date: String,
        batteryPercent: Int,
        tempC: Float,
        addTimeAt100Ms: Long
    ) {
        val existing = repository.getCareRecord(date)
        val updated = if (existing == null) {
            DailyCareRecord(
                date = date,
                timeAt100Ms = addTimeAt100Ms.coerceAtLeast(0L),
                minPercentSeen = batteryPercent,
                maxTempC = tempC
            )
        } else {
            existing.copy(
                timeAt100Ms = (existing.timeAt100Ms + addTimeAt100Ms).coerceAtLeast(0L),
                minPercentSeen = minOf(existing.minPercentSeen, batteryPercent),
                maxTempC = maxOf(existing.maxTempC, tempC)
            )
        }
        repository.upsertCareRecord(updated)
    }

    private fun isScreenInteractive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isInteractive
    }
}
