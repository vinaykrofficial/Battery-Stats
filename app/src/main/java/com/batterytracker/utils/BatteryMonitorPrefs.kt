package com.batterytracker.utils

import android.content.Context

/**
 * Supported Always-On Display (AOD) & Lockscreen experience presets selectable in Settings.
 */
enum class AodSolutionMode(val key: String) {
    LIVE_BADGE("live_badge"),
    CHARGING_DREAM("charging_dream"),
    AMOLED_WIDGETS("amoled_widgets");

    companion object {
        fun fromKey(key: String?): AodSolutionMode =
            entries.firstOrNull { it.key == key } ?: LIVE_BADGE
    }
}

/**
 * Stores persistent preferences for the always-on Battery Monitor, AOD experience mode,
 * Dynamic % status icon, Dynamic Island plug-in alert, quiet mode, and alerts.
 */
object BatteryMonitorPrefs {

    private const val PREFS_NAME = "battery_tracker_monitor_prefs"
    private const val KEY_HIDE_NOTIFICATION = "hide_notification"
    private const val KEY_DYNAMIC_PERCENT_ICON = "dynamic_percent_icon"
    private const val KEY_PLUG_DYNAMIC_ISLAND = "plug_dynamic_island"
    private const val KEY_OVERLAY_CAPSULE = "overlay_dynamic_capsule"
    private const val KEY_AOD_SOLUTION_MODE = "aod_solution_mode"
    private const val KEY_AUTO_LAUNCH_CHARGING_AOD = "auto_launch_charging_aod"
    private const val KEY_CHARGE_ALERT_ENABLED = "charge_alert_enabled"
    private const val KEY_CHARGE_ALERT_PCT = "charge_alert_pct"
    private const val KEY_TEMP_ALERT_ENABLED = "temp_alert_enabled"
    private const val KEY_TEMP_ALERT_C = "temp_alert_c"
    private const val KEY_COUNT_CALLS_AUTO = "count_calls_and_auto"
    private const val KEY_CALIBRATED_MAH = "calibrated_full_mah"
    private const val KEY_CALIBRATED_SAMPLES = "calibrated_samples"
    private const val KEY_LAST_CHARGE_ALERT_SESSION = "last_charge_alert_session"
    private const val KEY_LAST_TEMP_ALERT_MS = "last_temp_alert_ms"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isHideNotification(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HIDE_NOTIFICATION, false)

    fun setHideNotification(context: Context, hide: Boolean) {
        prefs(context).edit().putBoolean(KEY_HIDE_NOTIFICATION, hide).apply()
    }

    fun isChargeAlertEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CHARGE_ALERT_ENABLED, true)

    fun setChargeAlertEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CHARGE_ALERT_ENABLED, enabled).apply()
    }

    fun getChargeAlertThreshold(context: Context): Int =
        prefs(context).getInt(KEY_CHARGE_ALERT_PCT, 80).coerceIn(50, 100)

    fun setChargeAlertThreshold(context: Context, pct: Int) {
        prefs(context).edit().putInt(KEY_CHARGE_ALERT_PCT, pct.coerceIn(50, 100)).apply()
    }

    fun isTempAlertEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TEMP_ALERT_ENABLED, true)

    fun setTempAlertEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_TEMP_ALERT_ENABLED, enabled).apply()
    }

    fun getTempAlertThresholdC(context: Context): Int =
        prefs(context).getInt(KEY_TEMP_ALERT_C, 42).coerceIn(34, 50)

    fun setTempAlertThresholdC(context: Context, tempC: Int) {
        prefs(context).edit().putInt(KEY_TEMP_ALERT_C, tempC.coerceIn(34, 50)).apply()
    }

    fun isCountCallsAndAuto(context: Context): Boolean =
        prefs(context).getBoolean(KEY_COUNT_CALLS_AUTO, false)

    fun setCountCallsAndAuto(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_COUNT_CALLS_AUTO, enabled).apply()
    }

    fun getCalibratedFullMah(context: Context): Float =
        prefs(context).getFloat(KEY_CALIBRATED_MAH, 0f)

    fun getCalibratedSampleCount(context: Context): Int =
        prefs(context).getInt(KEY_CALIBRATED_SAMPLES, 0)

    fun recordCalibratedCapacitySample(context: Context, sampleMah: Float) {
        if (sampleMah !in 500f..15_000f) return
        val existing = getCalibratedFullMah(context)
        val count = getCalibratedSampleCount(context)
        val updated = if (existing <= 0f || count == 0) {
            sampleMah
        } else {
            // Smooth exponential moving average so noisy readings do not spike health %
            existing * 0.7f + sampleMah * 0.3f
        }
        prefs(context).edit()
            .putFloat(KEY_CALIBRATED_MAH, updated)
            .putInt(KEY_CALIBRATED_SAMPLES, (count + 1).coerceAtMost(10_000))
            .apply()
    }

    fun getLastChargeAlertSessionId(context: Context): Long =
        prefs(context).getLong(KEY_LAST_CHARGE_ALERT_SESSION, -1L)

    fun setLastChargeAlertSessionId(context: Context, sessionId: Long) {
        prefs(context).edit().putLong(KEY_LAST_CHARGE_ALERT_SESSION, sessionId).apply()
    }

    fun getLastTempAlertMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_TEMP_ALERT_MS, 0L)

    fun setLastTempAlertMs(context: Context, timestampMs: Long) {
        prefs(context).edit().putLong(KEY_LAST_TEMP_ALERT_MS, timestampMs).apply()
    }

    fun getAodSolutionMode(context: Context): AodSolutionMode =
        AodSolutionMode.fromKey(prefs(context).getString(KEY_AOD_SOLUTION_MODE, AodSolutionMode.LIVE_BADGE.key))

    fun setAodSolutionMode(context: Context, mode: AodSolutionMode) {
        prefs(context).edit().putString(KEY_AOD_SOLUTION_MODE, mode.key).apply()
    }

    fun isDynamicPercentIconEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DYNAMIC_PERCENT_ICON, true)

    fun setDynamicPercentIconEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DYNAMIC_PERCENT_ICON, enabled).apply()
    }

    fun isPlugDynamicIslandEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PLUG_DYNAMIC_ISLAND, true)

    fun setPlugDynamicIslandEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PLUG_DYNAMIC_ISLAND, enabled).apply()
    }

    fun isOverlayCapsuleEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_OVERLAY_CAPSULE, false)

    fun setOverlayCapsuleEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_OVERLAY_CAPSULE, enabled).apply()
    }

    fun isAutoLaunchChargingAodEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            KEY_AUTO_LAUNCH_CHARGING_AOD,
            getAodSolutionMode(context) == AodSolutionMode.CHARGING_DREAM
        )

    fun setAutoLaunchChargingAodEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_LAUNCH_CHARGING_AOD, enabled).apply()
    }
}
