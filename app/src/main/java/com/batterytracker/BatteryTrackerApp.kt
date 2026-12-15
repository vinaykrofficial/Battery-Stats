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
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_description)
            setShowBadge(false)
        }
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "charging_channel"
        const val NOTIFICATION_ID = 1001
    }
}
