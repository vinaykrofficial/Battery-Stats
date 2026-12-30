package com.batterytracker.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.ui.MainActivity
import com.batterytracker.utils.BatteryHealthEngine
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ChargingTechDetector
import com.batterytracker.utils.LivePowerTelemetry
import com.batterytracker.utils.UsageAndNetworkStatsHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

class BatteryWidgetCompactProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        BatteryWidgetUpdater.updateAsync(context.applicationContext)
    }
}

class BatteryWidgetStripProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        BatteryWidgetUpdater.updateAsync(context.applicationContext)
    }
}

/**
 * Updates both Minimal AMOLED Widgets (2x1 Compact Vitals & 4x1 Telemetry Strip) for Home Screen,
 * Android Lockscreen Widget Hub, and Samsung LockStar/AOD.
 */
object BatteryWidgetUpdater {

    fun updateAsync(context: Context) {
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val telemetry = ChargingTechDetector.readLiveTelemetry(appCtx)
                updateNow(appCtx, telemetry)
            }
        }
    }

    suspend fun updateNow(context: Context, telemetry: LivePowerTelemetry) {
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx)
        val compactIds = mgr.getAppWidgetIds(ComponentName(appCtx, BatteryWidgetCompactProvider::class.java))
        val stripIds = mgr.getAppWidgetIds(ComponentName(appCtx, BatteryWidgetStripProvider::class.java))
        if (compactIds.isEmpty() && stripIds.isEmpty()) return

        val db = ChargeDatabase.getInstance(appCtx)
        val sessions = db.chargeSessionDao().getAllSessionsOnce()
        val careRecords = db.batteryUsageDao().getRecentCareRecords(14)
        val activeDischarge = db.batteryUsageDao().getActiveDischargeSession()
        val health = BatteryHealthEngine.buildHealthSummary(appCtx, sessions, careRecords)

        val osScreenMs = if (activeDischarge != null) {
            UsageAndNetworkStatsHelper.queryScreenAndAppUsage(
                appCtx,
                activeDischarge.startTime,
                System.currentTimeMillis(),
                0
            ).first
        } else null
        val screenOnStr = BatteryUtils.formatSpacedDuration(osScreenMs ?: activeDischarge?.screenOnMs ?: 0L)

        val openAppIntent = PendingIntent.getActivity(
            appCtx,
            200,
            Intent(appCtx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val tech = ChargingTechDetector.detectActiveProtocol(telemetry)
        val green = Color.parseColor("#00E676")
        val amber = Color.parseColor("#FFD740")
        val stateColor = if (telemetry.isCharging) green else amber
        val healthText = health.healthPercent?.let { "$it%" } ?: "Calibrating"
        val careText = health.careScore?.let { "Care $it" } ?: "Care —"

        if (compactIds.isNotEmpty()) {
            val rv = RemoteViews(appCtx.packageName, R.layout.widget_battery_compact)
            rv.setOnClickPendingIntent(R.id.widget_compact_root, openAppIntent)
            rv.setTextViewText(R.id.tv_widget_compact_pct, "${telemetry.batteryPercent}%")
            rv.setTextColor(R.id.tv_widget_compact_state, stateColor)

            if (telemetry.isCharging) {
                val wText = if (telemetry.powerWatts > 0.1f) {
                    String.format(Locale.getDefault(), "%.1fW", telemetry.powerWatts)
                } else telemetry.plugLabel
                rv.setTextViewText(R.id.tv_widget_compact_state, "$wText • CHARGING")
                rv.setTextViewText(R.id.tv_widget_compact_line1, tech.protocolName)
                rv.setTextViewText(
                    R.id.tv_widget_compact_line2,
                    String.format(Locale.getDefault(), "%d mA • %.1f °C", telemetry.currentMa, telemetry.temperatureC)
                )
            } else {
                rv.setTextViewText(R.id.tv_widget_compact_state, "ON BATTERY")
                rv.setTextViewText(R.id.tv_widget_compact_line1, "Health $healthText • $careText")
                rv.setTextViewText(R.id.tv_widget_compact_line2, "Screen $screenOnStr • ${String.format(Locale.getDefault(), "%.1f °C", telemetry.temperatureC)}")
            }
            mgr.updateAppWidget(compactIds, rv)
        }

        if (stripIds.isNotEmpty()) {
            val rv = RemoteViews(appCtx.packageName, R.layout.widget_battery_strip)
            rv.setOnClickPendingIntent(R.id.widget_strip_root, openAppIntent)
            rv.setTextViewText(R.id.tv_strip_pct, "${telemetry.batteryPercent}%")
            rv.setTextColor(R.id.tv_strip_pct, stateColor)
            rv.setTextViewText(
                R.id.tv_strip_status,
                if (telemetry.isCharging) tech.protocolName else "On Battery"
            )
            rv.setTextViewText(
                R.id.tv_strip_power,
                String.format(Locale.getDefault(), "%.1f W", telemetry.powerWatts)
            )
            rv.setTextViewText(
                R.id.tv_strip_current,
                if (telemetry.isCharging) "+${telemetry.currentMa} mA" else "-${telemetry.currentMa} mA"
            )
            rv.setTextViewText(R.id.tv_strip_health, healthText)
            rv.setTextViewText(R.id.tv_strip_care, careText)
            rv.setTextViewText(R.id.tv_strip_screen, screenOnStr)
            rv.setTextViewText(
                R.id.tv_strip_temp,
                String.format(Locale.getDefault(), "%.1f °C", telemetry.temperatureC)
            )
            mgr.updateAppWidget(stripIds, rv)
        }
    }
}
