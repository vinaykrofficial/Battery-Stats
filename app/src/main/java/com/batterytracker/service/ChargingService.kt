package com.batterytracker.service

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.batterytracker.BatteryTrackerApp
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.data.repository.BatterySessionReconciler
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.ui.MainActivity
import com.batterytracker.ui.aod.ChargingAodActivity
import com.batterytracker.utils.BatteryHealthEngine
import com.batterytracker.utils.BatteryMonitorPrefs
import com.batterytracker.utils.BatteryStatusIconFactory
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ChargingTechDetector
import com.batterytracker.utils.LivePowerTelemetry
import com.batterytracker.utils.ThemeManager
import com.batterytracker.widget.BatteryWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Always-on Battery Monitor foreground service tracking both Charging sessions and On-Battery
 * usage (screen-on/off, kernel deep sleep, Wi-Fi/Mobile duration), Time at 100%, Calibration,
 * Quiet notification mode, and Charge/Temperature alerts.
 */
class ChargingService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var repository: ChargeRepository

    private var receiverRegistered = false
    private var periodicJob: Job? = null

    private var activeSessionId: Long = -1L
    private var activeSessionStartTime: Long = 0L
    private var activeSessionStartPercent: Int = 0
    private var activeSessionDate: String = ""
    private var activeChargeType: String = "AC"

    private var lastTelemetrySampleMs: Long = 0L
    private var lastTelemetryPercent: Int = -1
    private var lastDischargeSampleMs: Long = 0L
    private var lastDischargeSamplePercent: Int = -1
    private var lastDischargeSampleScreenOn: Boolean? = null

    private var lastTickWallMs: Long = 0L
    private var lastTickElapsedMs: Long = 0L
    private var lastTickUptimeMs: Long = 0L
    private var lastScreenActive: Boolean = false
    private var quietNotificationShown: Boolean = false
    private var lastKnownChargingState: Boolean? = null
    private var lastPlugPopupMs: Long = 0L
    private var lastAodLaunchMs: Long = 0L

    private val liveMonitorReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    serviceScope.launch {
                        val t = ChargingTechDetector.readLiveTelemetry(applicationContext, intent)
                        accountTimeDelta(t)
                        val session = BatterySessionReconciler.ensureChargingSessionStarted(
                            applicationContext,
                            forceNew = false
                        )
                        syncLocalChargeVars(session.id, session.startTime, session.startPercent, session.date, session.chargeType)
                        lastKnownChargingState = true
                        checkAlerts(t)
                        withContext(Dispatchers.Main) {
                            updateMonitorNotification(t)
                            triggerPlugInDynamicIsland(t)
                            maybeLaunchChargingAod(t, forceFromPlugEvent = true)
                        }
                        BatteryWidgetUpdater.updateNow(applicationContext, t)
                    }
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    serviceScope.launch {
                        val t = ChargingTechDetector.readLiveTelemetry(applicationContext, intent)
                        accountTimeDelta(t)
                        BatterySessionReconciler.finalizeChargingAndStartDischarge(applicationContext)
                        clearLocalChargeVars()
                        lastKnownChargingState = false
                        // Reset plug-in debouncers so an immediate replug always re-triggers AOD & Dynamic Island
                        lastPlugPopupMs = 0L
                        lastAodLaunchMs = 0L
                        withContext(Dispatchers.Main) {
                            cancelPlugInDynamicPopup()
                            cancelChargingAodLaunchNotification()
                            updateMonitorNotification(t)
                        }
                        BatteryWidgetUpdater.updateNow(applicationContext, t)
                    }
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF -> {
                    serviceScope.launch {
                        val t = ChargingTechDetector.readLiveTelemetry(applicationContext)
                        accountTimeDelta(t)
                        lastScreenActive = isScreenCountedActive()
                        if (!t.isCharging) {
                            recordDischargeSampleIfNeeded(t, force = true)
                        }
                        withContext(Dispatchers.Main) {
                            updateMonitorNotification(t)
                            // A double tap dismisses only the current presentation.
                            // Re-evaluate on the next screen-off while still charging.
                            if (intent.action == Intent.ACTION_SCREEN_OFF &&
                                t.isCharging && !ChargingAodActivity.isCurrentlyVisible
                            ) {
                                maybeLaunchChargingAod(t, forceFromPlugEvent = true)
                            }
                        }
                    }
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val telemetry = ChargingTechDetector.readLiveTelemetry(applicationContext, intent)
                    serviceScope.launch {
                        handleBatteryTick(telemetry)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val db = ChargeDatabase.getInstance(applicationContext)
        repository = ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao(), db.batteryUsageDao())

        lastTickWallMs = System.currentTimeMillis()
        lastTickElapsedMs = SystemClock.elapsedRealtime()
        lastTickUptimeMs = SystemClock.uptimeMillis()
        lastScreenActive = isScreenCountedActive()

        startForeground(BatteryTrackerApp.NOTIFICATION_ID, buildInitialNotification())

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(
            this,
            liveMonitorReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
        ChargingWatchdogJobService.schedule(applicationContext)
        startPeriodicSampler()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_MONITOR -> {
                serviceScope.launch {
                    withContext(NonCancellable) {
                        val t = ChargingTechDetector.readLiveTelemetry(applicationContext)
                        accountTimeDelta(t)
                    }
                    withContext(Dispatchers.Main) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_REFRESH_NOTIFICATION -> {
                quietNotificationShown = false
                serviceScope.launch {
                    val t = ChargingTechDetector.readLiveTelemetry(applicationContext)
                    withContext(Dispatchers.Main) { updateMonitorNotification(t) }
                    BatteryWidgetUpdater.updateNow(applicationContext, t)
                }
            }
            ACTION_TEST_PLUG_POPUP -> {
                serviceScope.launch {
                    val t = ChargingTechDetector.readLiveTelemetry(applicationContext)
                    withContext(Dispatchers.Main) { triggerPlugInDynamicIsland(t, force = true) }
                }
            }
            else -> {
                if (!ThemeManager.isAutoTrackEnabled(applicationContext)) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                val forceNew = intent?.getBooleanExtra(EXTRA_FORCE_NEW, false) ?: false
                val triggerPlugPopup = intent?.getBooleanExtra(EXTRA_PLUG_POPUP, false) ?: false
                serviceScope.launch {
                    BatterySessionReconciler.reconcileCurrentPowerState(applicationContext)
                    if (forceNew && BatteryUtils.isCharging(applicationContext)) {
                        val session = BatterySessionReconciler.ensureChargingSessionStarted(
                            applicationContext,
                            forceNew = true
                        )
                        syncLocalChargeVars(session.id, session.startTime, session.startPercent, session.date, session.chargeType)
                    } else {
                        repository.getActiveSession()?.let { s ->
                            syncLocalChargeVars(s.id, s.startTime, s.startPercent, s.date, s.chargeType)
                        }
                    }
                    val t = ChargingTechDetector.readLiveTelemetry(applicationContext)
                    lastKnownChargingState = t.isCharging
                    withContext(Dispatchers.Main) {
                        updateMonitorNotification(t)
                        if (triggerPlugPopup && t.isCharging) {
                            triggerPlugInDynamicIsland(t)
                            maybeLaunchChargingAod(t, forceFromPlugEvent = true)
                        }
                    }
                    BatteryWidgetUpdater.updateNow(applicationContext, t)
                }
            }
        }
        return START_STICKY
    }

    private fun startPeriodicSampler() {
        periodicJob?.cancel()
        periodicJob = serviceScope.launch {
            while (isActive) {
                val interval = if (BatteryUtils.isCharging(applicationContext)) 15_000L else 30_000L
                delay(interval)
                if (!ThemeManager.isAutoTrackEnabled(applicationContext)) continue
                val telemetry = ChargingTechDetector.readLiveTelemetry(applicationContext)
                handleBatteryTick(telemetry)
            }
        }
    }

    private suspend fun handleBatteryTick(telemetry: LivePowerTelemetry) {
        val prevCharging = lastKnownChargingState
        lastKnownChargingState = telemetry.isCharging
        val transitionedToCharging = prevCharging == false && telemetry.isCharging

        accountTimeDelta(telemetry)
        if (telemetry.isCharging) {
            if (activeSessionId <= 0L) {
                val s = BatterySessionReconciler.ensureChargingSessionStarted(applicationContext, forceNew = false)
                syncLocalChargeVars(s.id, s.startTime, s.startPercent, s.date, s.chargeType)
            }
            maybeRecordChargingTelemetry(telemetry)
            BatteryHealthEngine.updateCalibrationIfEligible(
                applicationContext,
                telemetry.batteryPercent,
                BatteryHealthEngine.readChargeCounterUah(applicationContext)
            )
        } else {
            if (activeSessionId > 0L) {
                BatterySessionReconciler.finalizeChargingAndStartDischarge(applicationContext)
                clearLocalChargeVars()
            } else if (repository.getActiveDischargeSession() == null) {
                BatterySessionReconciler.reconcileCurrentPowerState(applicationContext)
            }
            recordDischargeSampleIfNeeded(telemetry, force = false)
        }

        if (!telemetry.isCharging) {
            lastPlugPopupMs = 0L
            lastAodLaunchMs = 0L
        }

        checkAlerts(telemetry)
        withContext(Dispatchers.Main) {
            updateMonitorNotification(telemetry)
            if (transitionedToCharging) {
                triggerPlugInDynamicIsland(telemetry)
                maybeLaunchChargingAod(telemetry, forceFromPlugEvent = false)
            }
        }
        BatteryWidgetUpdater.updateNow(applicationContext, telemetry)
    }

    private suspend fun accountTimeDelta(telemetry: LivePowerTelemetry) {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowUptime = SystemClock.uptimeMillis()

        val wallDelta = (nowWall - lastTickWallMs).coerceIn(0L, 600_000L)
        val elapsedDelta = (nowElapsed - lastTickElapsedMs).coerceAtLeast(0L)
        val uptimeDelta = (nowUptime - lastTickUptimeMs).coerceAtLeast(0L)
        val deepSleepDelta = if (elapsedDelta > uptimeDelta) (elapsedDelta - uptimeDelta).coerceAtMost(wallDelta) else 0L

        val wasScreenActive = lastScreenActive
        lastTickWallMs = nowWall
        lastTickElapsedMs = nowElapsed
        lastTickUptimeMs = nowUptime
        lastScreenActive = isScreenCountedActive()

        val today = BatteryUtils.dateStringFromEpoch(nowWall)
        val timeAt100Add = if (telemetry.isCharging && telemetry.batteryPercent >= 100) wallDelta else 0L
        BatterySessionReconciler.updateCareRecordSnapshot(
            repository = repository,
            date = today,
            batteryPercent = telemetry.batteryPercent,
            tempC = telemetry.temperatureC,
            addTimeAt100Ms = timeAt100Add
        )

        if (!telemetry.isCharging && wallDelta > 0L) {
            val activeDischarge = repository.getActiveDischargeSession() ?: return
            val screenOnAdd = if (wasScreenActive) wallDelta else 0L
            val screenOffAdd = if (!wasScreenActive) wallDelta else 0L
            val (onWifi, onMobile) = activeNetworkTransport()

            val updated = activeDischarge.copy(
                screenOnMs = activeDischarge.screenOnMs + screenOnAdd,
                screenOffMs = activeDischarge.screenOffMs + screenOffAdd,
                deepSleepMs = activeDischarge.deepSleepMs + (if (!wasScreenActive) deepSleepDelta else 0L),
                wifiScreenOnMs = activeDischarge.wifiScreenOnMs + (if (onWifi && wasScreenActive) wallDelta else 0L),
                wifiScreenOffMs = activeDischarge.wifiScreenOffMs + (if (onWifi && !wasScreenActive) wallDelta else 0L),
                mobileScreenOnMs = activeDischarge.mobileScreenOnMs + (if (onMobile && wasScreenActive) wallDelta else 0L),
                mobileScreenOffMs = activeDischarge.mobileScreenOffMs + (if (onMobile && !wasScreenActive) wallDelta else 0L),
                endChargeUah = BatteryHealthEngine.readChargeCounterUah(applicationContext)
            )
            repository.updateDischarge(updated)
        }
    }

    private suspend fun maybeRecordChargingTelemetry(telemetry: LivePowerTelemetry) {
        val sid = activeSessionId
        if (sid <= 0L) return
        val now = System.currentTimeMillis()
        if (telemetry.batteryPercent == lastTelemetryPercent && (now - lastTelemetrySampleMs) < 15_000L) {
            return
        }
        lastTelemetryPercent = telemetry.batteryPercent
        lastTelemetrySampleMs = now
        val protocol = ChargingTechDetector.detectActiveProtocol(telemetry).protocolName
        repository.insertTelemetry(
            ChargeTelemetryPoint(
                sessionId = sid,
                date = activeSessionDate.ifBlank { BatteryUtils.dateStringFromEpoch(now) },
                timestamp = now,
                batteryPercent = telemetry.batteryPercent,
                currentMa = telemetry.currentMa,
                voltageMv = telemetry.voltageMv,
                powerWatts = telemetry.powerWatts,
                temperatureC = telemetry.temperatureC,
                detectedProtocol = protocol
            )
        )
    }

    private suspend fun recordDischargeSampleIfNeeded(telemetry: LivePowerTelemetry, force: Boolean) {
        val active = repository.getActiveDischargeSession() ?: return
        val now = System.currentTimeMillis()
        val screenOn = isScreenCountedActive()
        val changed = telemetry.batteryPercent != lastDischargeSamplePercent ||
            screenOn != lastDischargeSampleScreenOn ||
            (now - lastDischargeSampleMs) >= 300_000L
        if (!force && !changed) return

        lastDischargeSampleMs = now
        lastDischargeSamplePercent = telemetry.batteryPercent
        lastDischargeSampleScreenOn = screenOn
        repository.insertDischargeSample(
            DischargeSample(
                dischargeSessionId = active.id,
                timestamp = now,
                batteryPercent = telemetry.batteryPercent,
                isScreenOn = screenOn
            )
        )
    }

    private fun checkAlerts(telemetry: LivePowerTelemetry) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (telemetry.isCharging && BatteryMonitorPrefs.isChargeAlertEnabled(applicationContext)) {
            val targetPct = BatteryMonitorPrefs.getChargeAlertThreshold(applicationContext)
            if (telemetry.batteryPercent >= targetPct &&
                activeSessionId > 0L &&
                BatteryMonitorPrefs.getLastChargeAlertSessionId(applicationContext) != activeSessionId
            ) {
                BatteryMonitorPrefs.setLastChargeAlertSessionId(applicationContext, activeSessionId)
                mgr.notify(
                    BatteryTrackerApp.ALERT_CHARGE_NOTIFICATION_ID,
                    buildAlertNotification(
                        title = "Charge Target Reached (${telemetry.batteryPercent}%)",
                        text = "Battery reached your ${targetPct}% alert limit — unplug to reduce battery wear."
                    )
                )
            }
        }

        if (BatteryMonitorPrefs.isTempAlertEnabled(applicationContext)) {
            val limitC = BatteryMonitorPrefs.getTempAlertThresholdC(applicationContext)
            val now = System.currentTimeMillis()
            val lastAlert = BatteryMonitorPrefs.getLastTempAlertMs(applicationContext)
            if (telemetry.temperatureC >= limitC.toFloat() && (now - lastAlert) >= 600_000L) {
                BatteryMonitorPrefs.setLastTempAlertMs(applicationContext, now)
                val formattedTemp = String.format(Locale.getDefault(), "%.1f °C", telemetry.temperatureC)
                mgr.notify(
                    BatteryTrackerApp.ALERT_TEMP_NOTIFICATION_ID,
                    buildAlertNotification(
                        title = "High Battery Temperature ($formattedTemp)",
                        text = "Battery reached your ${limitC} °C limit. Consider pausing fast charging or heavy use."
                    )
                )
            }
        }
    }

    private suspend fun updateMonitorNotification(telemetry: LivePowerTelemetry) {
        val hide = BatteryMonitorPrefs.isHideNotification(applicationContext)
        if (hide) {
            if (!quietNotificationShown) {
                quietNotificationShown = true
                notifyMonitor(buildQuietNotification())
            }
            return
        }
        quietNotificationShown = false
        val note = if (telemetry.isCharging) {
            buildChargingNotification(telemetry)
        } else {
            val discharge = repository.getActiveDischargeSession()
            buildOnBatteryNotification(telemetry, discharge)
        }
        notifyMonitor(note)
    }

    private fun notifyMonitor(notification: Notification) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(BatteryTrackerApp.NOTIFICATION_ID, notification)
    }

    private fun syncLocalChargeVars(id: Long, startTime: Long, startPct: Int, date: String, chargeType: String) {
        activeSessionId = id
        activeSessionStartTime = startTime
        activeSessionStartPercent = startPct
        activeSessionDate = date
        activeChargeType = chargeType
    }

    private fun clearLocalChargeVars() {
        activeSessionId = -1L
        activeSessionStartTime = 0L
        activeSessionStartPercent = 0
        activeSessionDate = ""
        lastTelemetryPercent = -1
    }

    private fun isScreenCountedActive(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isInteractive) return true
        if (!BatteryMonitorPrefs.isCountCallsAndAuto(applicationContext)) return false

        val inCall = runCatching {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
        }.getOrDefault(false)
        if (inCall) return true

        val inCarMode = runCatching {
            val ui = getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
            ui.currentModeType == Configuration.UI_MODE_TYPE_CAR
        }.getOrDefault(false)
        return inCarMode
    }

    private fun activeNetworkTransport(): Pair<Boolean, Boolean> {
        return runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false to false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) to
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        }.getOrDefault(false to false)
    }

    override fun onDestroy() {
        periodicJob?.cancel()
        if (receiverRegistered) {
            runCatching { unregisterReceiver(liveMonitorReceiver) }
            receiverRegistered = false
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun launchAppPendingIntent(): PendingIntent {
        return PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun resolveSmallIcon(percent: Int, isCharging: Boolean): IconCompat {
        return if (BatteryMonitorPrefs.isDynamicPercentIconEnabled(applicationContext)) {
            BatteryStatusIconFactory.createLivePercentIcon(applicationContext, percent, isCharging)
        } else {
            IconCompat.createWithResource(applicationContext, R.drawable.ic_bolt)
        }
    }

    private fun buildInitialNotification(): Notification {
        if (BatteryMonitorPrefs.isHideNotification(this)) return buildQuietNotification()
        val livePct = BatteryUtils.getCurrentBatteryPercent(this)
        val isCharging = BatteryUtils.isCharging(this)
        return NotificationCompat.Builder(this, BatteryTrackerApp.CHANNEL_ID)
            .setSmallIcon(resolveSmallIcon(livePct, isCharging))
            .setContentTitle("BatteryTracker")
            .setContentText("Tracking charge & discharge cycles")
            .setContentIntent(launchAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun buildQuietNotification(): Notification {
        val livePct = BatteryUtils.getCurrentBatteryPercent(this)
        val isCharging = BatteryUtils.isCharging(this)
        return NotificationCompat.Builder(this, BatteryTrackerApp.CHANNEL_ID)
            .setSmallIcon(resolveSmallIcon(livePct, isCharging))
            .setContentTitle("BatteryTracker Monitor")
            .setContentText("Compact mode active • Background logging enabled")
            .setContentIntent(launchAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    private fun buildChargingNotification(telemetry: LivePowerTelemetry): Notification {
        val startFormatted = BatteryUtils.formatTime(activeSessionStartTime.takeIf { it > 0L } ?: System.currentTimeMillis())
        val currentPercent = telemetry.batteryPercent
        val gained = (currentPercent - activeSessionStartPercent).coerceAtLeast(0)
        val elapsed = BatteryUtils.formatDuration(
            activeSessionStartTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
            System.currentTimeMillis()
        )
        val powerStr = if (telemetry.powerWatts > 0.1f) {
            String.format(Locale.getDefault(), " • %.1f W", telemetry.powerWatts)
        } else ""

        return NotificationCompat.Builder(this, BatteryTrackerApp.CHANNEL_ID)
            .setSmallIcon(resolveSmallIcon(currentPercent, true))
            .setContentTitle("Charging ($activeChargeType) • $currentPercent% (+$gained%)$powerStr")
            .setContentText("Started $startFormatted ($activeSessionStartPercent%) • $elapsed")
            .setContentIntent(launchAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun buildOnBatteryNotification(
        telemetry: LivePowerTelemetry,
        discharge: com.batterytracker.data.db.DischargeSession?
    ): Notification {
        val now = System.currentTimeMillis()
        val startMs = discharge?.startTime ?: now
        val totalOnBattery = BatteryUtils.formatSpacedDuration(now - startMs)
        val screenOn = BatteryUtils.formatSpacedDuration(discharge?.screenOnMs ?: 0L)
        val usedPct = ((discharge?.startPercent ?: telemetry.batteryPercent) - telemetry.batteryPercent).coerceAtLeast(0)
        val sinceTime = BatteryUtils.formatTime(startMs)

        return NotificationCompat.Builder(this, BatteryTrackerApp.CHANNEL_ID)
            .setSmallIcon(resolveSmallIcon(telemetry.batteryPercent, false))
            .setContentTitle("Discharging • ${telemetry.batteryPercent}% (-$usedPct%)")
            .setContentText("Elapsed $totalOnBattery • Screen $screenOn • Unplugged $sinceTime")
            .setContentIntent(launchAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun triggerPlugInDynamicIsland(telemetry: LivePowerTelemetry, force: Boolean = false) {
        if (!force && (ChargingAodActivity.isCurrentlyVisible ||
                (telemetry.isCharging && BatteryMonitorPrefs.isAutoLaunchChargingAodEnabled(applicationContext)))
        ) {
            return
        }
        val now = System.currentTimeMillis()
        if (!force && (now - lastPlugPopupMs) < 6_000L) return
        lastPlugPopupMs = now

        val tech = ChargingTechDetector.detectActiveProtocol(telemetry)
        val protocolShort = if (telemetry.isCharging) tech.protocolName else "Standby Demo"

        if (BatteryMonitorPrefs.isPlugDynamicIslandEnabled(applicationContext)) {
            val powerStr = if (telemetry.powerWatts > 0.1f) {
                String.format(Locale.getDefault(), "%.1f W • %d mA", telemetry.powerWatts, telemetry.currentMa)
            } else {
                String.format(Locale.getDefault(), "%.2f V • %s", telemetry.voltageVolts, telemetry.plugLabel)
            }
            val liveUpdateExtras = Bundle().apply {
                putBoolean("android.requestPromotedOngoing", true)
            }
            val popup = NotificationCompat.Builder(this, BatteryTrackerApp.PLUG_POPUP_CHANNEL_ID)
                .setSmallIcon(resolveSmallIcon(telemetry.batteryPercent, true))
                .setColor(0xFF00A854.toInt())
                .setContentTitle("Charger Connected • ${telemetry.batteryPercent}%")
                .setContentText("$protocolShort • $powerStr")
                .setSubText(protocolShort)
                .setProgress(100, telemetry.batteryPercent.coerceIn(0, 100), false)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setTimeoutAfter(8_500L)
                .addExtras(liveUpdateExtras)
                .setContentIntent(launchAppPendingIntent())
                .build()

            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(BatteryTrackerApp.PLUG_POPUP_NOTIFICATION_ID, popup)
        }

        if (BatteryMonitorPrefs.isOverlayCapsuleEnabled(applicationContext) &&
            DynamicChargingOverlay.canDrawOverlays(applicationContext)
        ) {
            DynamicChargingOverlay.show(applicationContext, telemetry, protocolShort)
        }
    }

    private fun cancelPlugInDynamicPopup() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.cancel(BatteryTrackerApp.PLUG_POPUP_NOTIFICATION_ID)
        DynamicChargingOverlay.dismiss(applicationContext)
    }

    private fun cancelChargingAodLaunchNotification() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.cancel(BatteryTrackerApp.AOD_LAUNCH_NOTIFICATION_ID)
    }

    private fun maybeLaunchChargingAod(telemetry: LivePowerTelemetry, forceFromPlugEvent: Boolean) {
        if (!telemetry.isCharging) return
        if (!ThemeManager.isAutoTrackEnabled(applicationContext)) return
        if (!BatteryMonitorPrefs.isAutoLaunchChargingAodEnabled(applicationContext)) return

        val now = System.currentTimeMillis()
        if (!forceFromPlugEvent && (now - lastAodLaunchMs) < 5_000L) return
        if (forceFromPlugEvent && (now - lastAodLaunchMs) < 1_500L) return
        lastAodLaunchMs = now

        val aodIntent = Intent(applicationContext, ChargingAodActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
            putExtra(ChargingAodActivity.EXTRA_AUTO_LAUNCHED, true)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val lockedOrAsleep = !pm.isInteractive || km.isKeyguardLocked
        val hasOverlayBalExemption = DynamicChargingOverlay.canDrawOverlays(applicationContext)

        if (hasOverlayBalExemption || !lockedOrAsleep) {
            runCatching { startActivity(aodIntent) }
        }

        // Also issue lockscreen fullScreenIntent fallback when locked/asleep or without overlay BAL exemption
        if (lockedOrAsleep || !hasOverlayBalExemption) {
            val pending = PendingIntent.getActivity(
                applicationContext,
                305,
                aodIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val tech = ChargingTechDetector.detectActiveProtocol(telemetry)
            val aodNote = NotificationCompat.Builder(this, BatteryTrackerApp.PLUG_POPUP_CHANNEL_ID)
                .setSmallIcon(resolveSmallIcon(telemetry.batteryPercent, true))
                .setContentTitle("Charging AOD • ${telemetry.batteryPercent}%")
                .setContentText(tech.protocolName)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setFullScreenIntent(pending, true)
                .setAutoCancel(true)
                .setTimeoutAfter(4_000L)
                .build()
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(BatteryTrackerApp.AOD_LAUNCH_NOTIFICATION_ID, aodNote)
        }
    }

    private fun buildAlertNotification(title: String, text: String): Notification {
        return NotificationCompat.Builder(this, BatteryTrackerApp.ALERTS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(launchAppPendingIntent())
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
    }

    companion object {
        const val ACTION_START_MONITOR = "com.batterytracker.action.START_MONITOR"
        const val ACTION_STOP_MONITOR = "com.batterytracker.action.STOP_MONITOR"
        const val ACTION_REFRESH_NOTIFICATION = "com.batterytracker.action.REFRESH_NOTIFICATION"
        const val ACTION_TEST_PLUG_POPUP = "com.batterytracker.action.TEST_PLUG_POPUP"
        const val EXTRA_FORCE_NEW = "extra_force_new"
        const val EXTRA_PLUG_POPUP = "extra_plug_popup"

        fun start(context: Context, forceNew: Boolean) {
            startMonitorSafely(context, forceNewCharge = forceNew)
        }

        fun startMonitorSafely(
            context: Context,
            forceNewCharge: Boolean = false,
            triggerPlugPopup: Boolean = false
        ) {
            val appCtx = context.applicationContext
            if (!ThemeManager.isAutoTrackEnabled(appCtx)) return
            val intent = Intent(appCtx, ChargingService::class.java).apply {
                action = ACTION_START_MONITOR
                putExtra(EXTRA_FORCE_NEW, forceNewCharge)
                putExtra(EXTRA_PLUG_POPUP, triggerPlugPopup)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun stopMonitor(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, ChargingService::class.java).apply {
                action = ACTION_STOP_MONITOR
            }
            runCatching { appCtx.startService(intent) }
        }

        fun refreshNotification(context: Context) {
            val appCtx = context.applicationContext
            if (!ThemeManager.isAutoTrackEnabled(appCtx)) return
            val intent = Intent(appCtx, ChargingService::class.java).apply {
                action = ACTION_REFRESH_NOTIFICATION
            }
            runCatching { appCtx.startService(intent) }
        }

        fun triggerPlugTestPopup(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, ChargingService::class.java).apply {
                action = ACTION_TEST_PLUG_POPUP
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }
    }
}
