package com.batterytracker.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.batterytracker.BatteryTrackerApp
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.ui.MainActivity
import com.batterytracker.utils.BatteryUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChargingService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var repository: ChargeRepository
    private var receiverRegistered = false
    private var activeSessionStartTime: Long = 0L
    private var activeSessionStartPercent: Int = 0
    private var activeChargeType: String = "AC"
    private var isFinalizing = false

    private val liveBatteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    if (activeSessionStartTime > 0L) {
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                        val pct = if (level >= 0 && scale > 0) (level * 100) / scale
                        else BatteryUtils.getCurrentBatteryPercent(applicationContext)
                        updateNotification(pct)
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
        repository = ChargeRepository(db.chargeSessionDao())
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
        val batteryPercent = BatteryUtils.getCurrentBatteryPercent(applicationContext)
        val chargeType = BatteryUtils.getChargeSourceLabel(applicationContext)
        val date = BatteryUtils.todayDateString()

        serviceScope.launch {
            val existing = repository.getActiveSession()
            if (existing != null && !forceNewSession) {
                activeSessionStartTime = existing.startTime
                activeSessionStartPercent = existing.startPercent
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
                repository.insert(session)
                activeSessionStartTime = now
                activeSessionStartPercent = batteryPercent
                activeChargeType = chargeType
            }

            withContext(Dispatchers.Main) {
                updateNotification(batteryPercent)
            }
        }
    }

    private fun finalizeAndStop() {
        if (isFinalizing) return
        isFinalizing = true
        val endTime = System.currentTimeMillis()
        val endPercent = BatteryUtils.getCurrentBatteryPercent(applicationContext)

        serviceScope.launch {
            withContext(NonCancellable) {
                val active = repository.getActiveSession()
                if (active != null) {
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

    private fun updateNotification(currentPercent: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(BatteryTrackerApp.NOTIFICATION_ID, buildChargingNotification(currentPercent))
    }

    override fun onDestroy() {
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

    private fun buildChargingNotification(currentPercent: Int): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val startFormatted = BatteryUtils.formatTime(activeSessionStartTime)
        val gained = (currentPercent - activeSessionStartPercent).coerceAtLeast(0)
        val elapsed = BatteryUtils.formatDuration(activeSessionStartTime, System.currentTimeMillis())

        return NotificationCompat.Builder(this, BatteryTrackerApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle("Charging ($activeChargeType) • $currentPercent% (+$gained%)")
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
