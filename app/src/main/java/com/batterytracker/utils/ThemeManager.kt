package com.batterytracker.utils

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.util.TypedValue
import androidx.annotation.AttrRes
import androidx.appcompat.app.AppCompatDelegate
import com.batterytracker.R

enum class ThemeBaseMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(key: String?): ThemeBaseMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

object ThemeManager {

    private const val PREFS_NAME = "battery_tracker_prefs"
    private const val KEY_THEME_MODE = "theme_base_mode"
    private const val KEY_AMOLED = "amoled_dark_enabled"
    private const val KEY_AUTO_TRACK = "auto_track_enabled"
    private const val KEY_ONBOARDING_DONE = "onboarding_completed"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getThemeBaseMode(context: Context): ThemeBaseMode {
        val raw = prefs(context).getString(KEY_THEME_MODE, ThemeBaseMode.SYSTEM.key)
        return ThemeBaseMode.fromKey(raw)
    }

    fun setThemeBaseMode(context: Context, mode: ThemeBaseMode) {
        prefs(context).edit().putString(KEY_THEME_MODE, mode.key).apply()
        applyAppNightMode(context)
    }

    fun isAmoledEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AMOLED, false)

    fun setAmoledEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AMOLED, enabled).apply()
    }

    fun isAutoTrackEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_TRACK, true)

    fun setAutoTrackEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_TRACK, enabled).apply()
    }

    fun hasCompletedOnboarding(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ONBOARDING_DONE, false)

    fun setOnboardingCompleted(context: Context, completed: Boolean) {
        prefs(context).edit().putBoolean(KEY_ONBOARDING_DONE, completed).apply()
    }

    fun applyAppNightMode(context: Context) {
        val delegateMode = when (getThemeBaseMode(context)) {
            ThemeBaseMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeBaseMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeBaseMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
        AppCompatDelegate.setDefaultNightMode(delegateMode)
    }

    fun isDarkCurrentlyActive(context: Context): Boolean {
        return when (getThemeBaseMode(context)) {
            ThemeBaseMode.LIGHT -> false
            ThemeBaseMode.DARK -> true
            ThemeBaseMode.SYSTEM -> {
                val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                uiMode == Configuration.UI_MODE_NIGHT_YES
            }
        }
    }

    fun applyActivityTheme(activity: Activity) {
        if (isDarkCurrentlyActive(activity) && isAmoledEnabled(activity)) {
            activity.setTheme(R.style.Theme_BatteryTracker_Amoled)
        } else {
            activity.setTheme(R.style.Theme_BatteryTracker)
        }
    }

    fun resolveColor(context: Context, @AttrRes attrRes: Int): Int {
        val typedValue = TypedValue()
        context.theme.resolveAttribute(attrRes, typedValue, true)
        return typedValue.data
    }
}
