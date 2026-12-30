package com.batterytracker

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.utils.ThemeManager

class BatteryTrackerApp : Application() {

    val database: ChargeDatabase by lazy {
        ChargeDatabase.getInstance(this)
    }

    override fun onCreate() {
        super.onCreate()
        ThemeManager.applyAppNightMode(this)
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val monitorChannel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_description)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(monitorChannel)

        val alertsChannel = NotificationChannel(
            ALERTS_CHANNEL_ID,
            "Battery & Temperature Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts when charge reaches target % or battery temperature exceeds limit"
            setShowBadge(true)
        }
        notificationManager.createNotificationChannel(alertsChannel)
    }

    companion object {
        const val CHANNEL_ID = "charging_channel"
        const val ALERTS_CHANNEL_ID = "battery_alerts_channel"
        const val NOTIFICATION_ID = 1001
        const val ALERT_CHARGE_NOTIFICATION_ID = 1002
        const val ALERT_TEMP_NOTIFICATION_ID = 1003
    }
}
