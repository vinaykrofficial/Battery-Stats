package com.batterytracker.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.batterytracker.BatteryTrackerApp
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.ui.MainActivity
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ChargingTechDetector
import com.batterytracker.utils.LivePowerTelemetry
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

class ChargingService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var repository: ChargeRepository
    private var receiverRegistered = false
    private var activeSessionId: Long = -1L
    private var activeSessionStartTime: Long = 0L
    private var activeSessionStartPercent: Int = 0
    private var activeSessionDate: String = ""
    private var activeChargeType: String = "AC"
    private var lastRecordedPercent: Int = -1
    private var lastRecordedTimestamp: Long = 0L
    private var periodicJob: Job? = null
    private var isFinalizing = false

    private val liveBatteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    if (activeSessionId > 0L) {
                        val telemetry = ChargingTechDetector.readLiveTelemetry(applicationContext, intent)
                        maybeRecordTelemetry(telemetry, force = telemetry.batteryPercent != lastRecordedPercent)
                        updateNotification(telemetry)
                    }
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    finalizeAndStop()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val db = ChargeDatabase.getInstance(applicationContext)
        repository = ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao())
        startForeground(BatteryTrackerApp.NOTIFICATION_ID, buildInitialNotification())

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(
            this,
            liveBatteryReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
        startPeriodicSampler()
    }

    private fun startPeriodicSampler() {
        periodicJob?.cancel()
        periodicJob = serviceScope.launch {
            while (isActive) {
                delay(15_000L)
                if (activeSessionId > 0L && !isFinalizing) {
                    val telemetry = ChargingTechDetector.readLiveTelemetry(applicationContext)
                    maybeRecordTelemetry(telemetry, force = false)
                    withContext(Dispatchers.Main) {
                        updateNotification(telemetry)
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_CHARGING -> {
                finalizeAndStop()
                return START_NOT_STICKY
            }
            else -> {
                val forceNewSession = intent?.getBooleanExtra(EXTRA_FORCE_NEW, false) ?: false
                startOrResumeSession(forceNewSession)
            }
        }
        return START_STICKY
    }

    private fun startOrResumeSession(forceNewSession: Boolean) {
        val now = System.currentTimeMillis()
        val telemetry = ChargingTechDetector.readLiveTelemetry(applicationContext)
        val batteryPercent = telemetry.batteryPercent
        val chargeType = telemetry.plugLabel.takeIf { it != "Battery" } ?: "AC"
        val date = BatteryUtils.todayDateString()

        serviceScope.launch {
            val existing = repository.getActiveSession()
            if (existing != null && !forceNewSession) {
                activeSessionId = existing.id
                activeSessionStartTime = existing.startTime
                activeSessionStartPercent = existing.startPercent
                activeSessionDate = existing.date
                activeChargeType = existing.chargeType
            } else {
                if (existing != null) {
                    repository.update(
                        existing.copy(
                            endTime = now - 1,
                            endPercent = batteryPercent
                        )
                    )
                }
                val session = ChargeSession(
                    startTime = now,
                    startPercent = batteryPercent,
                    date = date,
                    chargeType = chargeType
                )
                activeSessionId = repository.insert(session)
                activeSessionStartTime = now
                activeSessionStartPercent = batteryPercent
                activeSessionDate = date
                activeChargeType = chargeType
                lastRecordedPercent = -1
                lastRecordedTimestamp = 0L
            }

            maybeRecordTelemetry(telemetry, force = true)

            withContext(Dispatchers.Main) {
                updateNotification(telemetry)
            }
        }
    }

    private fun maybeRecordTelemetry(telemetry: LivePowerTelemetry, force: Boolean) {
        val sessionId = activeSessionId
        if (sessionId <= 0L || isFinalizing) return
        val now = System.currentTimeMillis()
        val percentChanged = telemetry.batteryPercent != lastRecordedPercent
        val intervalElapsed = (now - lastRecordedTimestamp) >= 15_000L
        if (!force && !percentChanged && !intervalElapsed) return

        lastRecordedPercent = telemetry.batteryPercent
        lastRecordedTimestamp = now

        val protocol = ChargingTechDetector.detectActiveProtocol(telemetry).protocolName
        val point = ChargeTelemetryPoint(
            sessionId = sessionId,
            date = activeSessionDate.ifBlank { BatteryUtils.todayDateString() },
            timestamp = now,
            batteryPercent = telemetry.batteryPercent,
            currentMa = telemetry.currentMa,
            voltageMv = telemetry.voltageMv,
            powerWatts = telemetry.powerWatts,
            temperatureC = telemetry.temperatureC,
            detectedProtocol = protocol
        )

        serviceScope.launch {
            repository.insertTelemetry(point)
        }
    }

    private fun finalizeAndStop() {
        if (isFinalizing) return
        isFinalizing = true
        periodicJob?.cancel()
        val endTime = System.currentTimeMillis()
        val telemetry = ChargingTechDetector.readLiveTelemetry(applicationContext)
        val endPercent = telemetry.batteryPercent

        serviceScope.launch {
            withContext(NonCancellable) {
                val active = repository.getActiveSession()
                if (active != null) {
                    val protocol = ChargingTechDetector.detectActiveProtocol(telemetry).protocolName
                    repository.insertTelemetry(
                        ChargeTelemetryPoint(
                            sessionId = active.id,
                            date = active.date,
                            timestamp = endTime,
                            batteryPercent = endPercent,
                            currentMa = telemetry.currentMa,
                            voltageMv = telemetry.voltageMv,
                            powerWatts = telemetry.powerWatts,
                            temperatureC = telemetry.temperatureC,
                            detectedProtocol = protocol
                        )
                    )
                    repository.update(
                        active.copy(
                            endTime = endTime,
                            endPercent = endPercent
                        )
                    )
                }
            }
            withContext(Dispatchers.Main) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun updateNotification(telemetry: LivePowerTelemetry) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(BatteryTrackerApp.NOTIFICATION_ID, buildChargingNotification(telemetry))
    }

    override fun onDestroy() {
        periodicJob?.cancel()
        if (receiverRegistered) {
            try {
                unregisterReceiver(liveBatteryReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        if (!isFinalizing) {
            val endTime = System.currentTimeMillis()
            val endPercent = BatteryUtils.getCurrentBatteryPercent(applicationContext)
            CoroutineScope(Dispatchers.IO).launch {
                val active = repository.getActiveSession()
                if (active != null && !BatteryUtils.isCharging(applicationContext)) {
                    repository.update(
                        active.copy(
                            endTime = endTime,
                            endPercent = endPercent
                        )
                    )
                }
            }
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildInitialNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, BatteryTrackerApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle("BatteryTracker")
            .setContentText("Monitoring charging session...")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun buildChargingNotification(telemetry: LivePowerTelemetry): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val startFormatted = BatteryUtils.formatTime(activeSessionStartTime)
        val currentPercent = telemetry.batteryPercent
        val gained = (currentPercent - activeSessionStartPercent).coerceAtLeast(0)
        val elapsed = BatteryUtils.formatDuration(activeSessionStartTime, System.currentTimeMillis())
        val powerStr = if (telemetry.powerWatts > 0.1f) {
            String.format(Locale.getDefault(), " • %.1fW", telemetry.powerWatts)
        } else ""

        return NotificationCompat.Builder(this, BatteryTrackerApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle("Charging ($activeChargeType) • $currentPercent% (+$gained%)$powerStr")
            .setContentText("Started $startFormatted (${activeSessionStartPercent}%) • $elapsed")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        const val ACTION_START_CHARGING = "com.batterytracker.action.START_CHARGING"
        const val ACTION_STOP_CHARGING = "com.batterytracker.action.STOP_CHARGING"
        const val EXTRA_FORCE_NEW = "extra_force_new"

        fun start(context: Context, forceNew: Boolean) {
            val intent = Intent(context, ChargingService::class.java).apply {
                action = ACTION_START_CHARGING
                putExtra(EXTRA_FORCE_NEW, forceNew)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
