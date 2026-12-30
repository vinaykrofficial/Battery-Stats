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

    private const val MAX_SANE_CHARGE_MS = 14L * 3_600_000L
    private const val MAX_NEGATIVE_GAIN_MS = 2L * 3_600_000L
    private const val STALE_TELEMETRY_GAP_MS = 90L * 60_000L

    sealed class SanitizeDecision {
        object Keep : SanitizeDecision()
        data class Repair(val fixedEndTime: Long, val fixedEndPercent: Int) : SanitizeDecision()
        object Delete : SanitizeDecision()
    }

    private val mutex = Mutex()

    private fun repo(context: Context): ChargeRepository {
        val db = ChargeDatabase.getInstance(context.applicationContext)
        return ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao(), db.batteryUsageDao())
    }

    /**
     * Pure deterministic check that detects phantom multi-day or negative-gain charging sessions
     * caused by missed unplug broadcasts in older builds, recovering valid telemetry if present
     * or removing impossible orphan rows cleanly.
     */
    fun evaluateSessionIntegrity(
        session: ChargeSession,
        telemetry: List<ChargeTelemetryPoint>,
        nowMs: Long = System.currentTimeMillis()
    ): SanitizeDecision {
        val endT = session.endTime
        if (endT == null) {
            if (nowMs - session.startTime <= MAX_SANE_CHARGE_MS) return SanitizeDecision.Keep
            val saneTelemetry = telemetry.filter {
                it.timestamp > session.startTime &&
                    it.timestamp <= session.startTime + MAX_SANE_CHARGE_MS &&
                    it.batteryPercent >= session.startPercent
            }
            val lastGood = saneTelemetry.lastOrNull()
            return if (lastGood != null && lastGood.batteryPercent > session.startPercent) {
                SanitizeDecision.Repair(lastGood.timestamp, lastGood.batteryPercent)
            } else {
                SanitizeDecision.Delete
            }
        }

        val durationMs = (endT - session.startTime).coerceAtLeast(0L)
        val endPct = session.endPercent ?: session.startPercent
        val isOverlong = durationMs > MAX_SANE_CHARGE_MS
        val isDropOverTime = durationMs > MAX_NEGATIVE_GAIN_MS && endPct < session.startPercent

        if (!isOverlong && !isDropOverTime) {
            return SanitizeDecision.Keep
        }

        val saneTelemetry = telemetry.filter {
            it.timestamp > session.startTime &&
                it.timestamp <= session.startTime + MAX_SANE_CHARGE_MS &&
                it.batteryPercent >= session.startPercent
        }
        val lastGood = saneTelemetry.lastOrNull()
        if (lastGood != null &&
            (lastGood.batteryPercent > session.startPercent || (lastGood.timestamp - session.startTime) >= 60_000L)
        ) {
            return SanitizeDecision.Repair(lastGood.timestamp, lastGood.batteryPercent)
        }
        return SanitizeDecision.Delete
    }

    suspend fun sanitizeCorruptedSessions(context: Context) = mutex.withLock {
        val repository = repo(context)
        val all = repository.getAllSessionsOnce()
        val now = System.currentTimeMillis()
        all.forEach { session ->
            val telemetry = repository.getTelemetryListForSession(session.id)
            when (val decision = evaluateSessionIntegrity(session, telemetry, now)) {
                is SanitizeDecision.Keep -> Unit
                is SanitizeDecision.Repair -> {
                    repository.update(
                        session.copy(
                            endTime = decision.fixedEndTime,
                            endPercent = decision.fixedEndPercent
                        )
                    )
                }
                is SanitizeDecision.Delete -> {
                    repository.deleteTelemetryForSession(session.id)
                    repository.deleteById(session.id)
                }
            }
        }
    }

    private suspend fun closeOrphanChargeSafely(
        repository: ChargeRepository,
        stale: ChargeSession,
        nowMs: Long,
        fallbackPct: Int
    ) {
        val lastTel = repository.getLatestTelemetryForSession(stale.id)
        if (lastTel != null && (nowMs - lastTel.timestamp) > STALE_TELEMETRY_GAP_MS) {
            if (lastTel.timestamp > stale.startTime &&
                (lastTel.timestamp - stale.startTime) <= MAX_SANE_CHARGE_MS &&
                lastTel.batteryPercent >= stale.startPercent
            ) {
                repository.update(
                    stale.copy(
                        endTime = lastTel.timestamp,
                        endPercent = lastTel.batteryPercent
                    )
                )
            } else {
                repository.deleteTelemetryForSession(stale.id)
                repository.deleteById(stale.id)
            }
            return
        }

        val elapsedMs = (nowMs - stale.startTime).coerceAtLeast(0L)
        if (elapsedMs > MAX_SANE_CHARGE_MS ||
            (elapsedMs > MAX_NEGATIVE_GAIN_MS && fallbackPct < stale.startPercent)
        ) {
            if (lastTel != null &&
                lastTel.timestamp > stale.startTime &&
                (lastTel.timestamp - stale.startTime) <= MAX_SANE_CHARGE_MS &&
                lastTel.batteryPercent >= stale.startPercent
            ) {
                repository.update(
                    stale.copy(
                        endTime = lastTel.timestamp,
                        endPercent = lastTel.batteryPercent
                    )
                )
            } else {
                repository.deleteTelemetryForSession(stale.id)
                repository.deleteById(stale.id)
            }
            return
        }

        repository.update(
            stale.copy(
                endTime = (nowMs - 1).coerceAtLeast(stale.startTime + 1L),
                endPercent = fallbackPct
            )
        )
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
            if ((nowMs - primary.startTime) <= MAX_SANE_CHARGE_MS) {
                if (activeList.size > 1) {
                    activeList.dropLast(1).forEach { stale ->
                        closeOrphanChargeSafely(repository, stale, nowMs, pct)
                    }
                }
                return@withLock primary
            }
        }

        activeList.forEach { stale ->
            closeOrphanChargeSafely(repository, stale, nowMs, pct)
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
            val ageMs = (nowMs - active.startTime).coerceAtLeast(0L)
            val lastTel = repository.getLatestTelemetryForSession(active.id)
            val gapSinceTelMs = lastTel?.let { nowMs - it.timestamp } ?: ageMs
            if (ageMs > MAX_SANE_CHARGE_MS || gapSinceTelMs > STALE_TELEMETRY_GAP_MS) {
                closeOrphanChargeSafely(repository, active, nowMs, pct)
            } else {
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
