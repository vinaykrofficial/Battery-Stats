package com.batterytracker.ui.aod

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.batterytracker.BatteryTrackerApp
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.service.DynamicChargingOverlay
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ChargingTechDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure #000000 OLED Charging Always-On Display screen:
 * - Shows cleanly over the Lockscreen without dismissing security lock.
 * - Cancels lockscreen launch notifications and cancels duplicate coroutine tickers.
 * - Auto-closes cleanly when the charger disconnects so subsequent plug-ins always re-trigger AOD.
 */
class ChargingAodActivity : AppCompatActivity() {

    private lateinit var aodView: BatteryAodView
    private var receiverRegistered = false
    private var refreshJob: Job? = null
    private var activeStartMs = 0L
    private var autoLaunched = false
    private var closeOnDisconnect = false

    private val powerAndBatteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_DISCONNECTED -> {
                    if (closeOnDisconnect) {
                        dismissSafely()
                    } else {
                        val t = ChargingTechDetector.readLiveTelemetry(this@ChargingAodActivity)
                        aodView.updateTelemetry(t, activeStartMs)
                    }
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val t = ChargingTechDetector.readLiveTelemetry(this@ChargingAodActivity, intent)
                    if (t.isCharging) {
                        closeOnDisconnect = true
                        aodView.updateTelemetry(t, activeStartMs)
                    } else if (closeOnDisconnect) {
                        dismissSafely()
                    } else {
                        aodView.updateTelemetry(t, activeStartMs)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyFlagsAndIntent(intent)

        aodView = BatteryAodView(this).apply {
            isClickable = true
            isFocusable = true
        }
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                aodView.flashExitHint()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                dismissSafely()
                return true
            }
        })
        aodView.setOnTouchListener { v, event ->
            detector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            true
        }
        setContentView(aodView)
        enterImmersiveMode()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(
            this,
            powerAndBatteryReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyFlagsAndIntent(intent)
        enterImmersiveMode()
        startTickerLoop()
    }

    private fun applyFlagsAndIntent(intent: Intent?) {
        autoLaunched = intent?.getBooleanExtra(EXTRA_AUTO_LAUNCHED, false) ?: false
        closeOnDisconnect = autoLaunched || BatteryUtils.isCharging(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
        val lp = window.attributes
        lp.screenBrightness = 0.12f
        window.attributes = lp
    }

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Hide status bar only so Android does not pop the bright white ImmersiveModeConfirmation sheet over AOD
            window.insetsController?.hide(WindowInsets.Type.statusBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    override fun onResume() {
        super.onResume()
        isCurrentlyVisible = true
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.cancel(BatteryTrackerApp.AOD_LAUNCH_NOTIFICATION_ID)
        mgr.cancel(BatteryTrackerApp.PLUG_POPUP_NOTIFICATION_ID)
        DynamicChargingOverlay.dismiss(this)

        aodView.startPixelShift()
        startTickerLoop()
    }

    private fun startTickerLoop() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            while (isActive) {
                activeStartMs = withContext(Dispatchers.IO) {
                    runCatching {
                        ChargeDatabase.getInstance(applicationContext)
                            .chargeSessionDao()
                            .getActiveSession()
                            ?.startTime ?: 0L
                    }.getOrDefault(0L)
                }
                val t = ChargingTechDetector.readLiveTelemetry(this@ChargingAodActivity)
                if (t.isCharging) {
                    closeOnDisconnect = true
                } else if (closeOnDisconnect) {
                    dismissSafely()
                    break
                }
                aodView.updateTelemetry(t, activeStartMs)
                delay(5_000L)
            }
        }
    }

    override fun onPause() {
        isCurrentlyVisible = false
        refreshJob?.cancel()
        refreshJob = null
        aodView.stopPixelShift()
        super.onPause()
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(powerAndBatteryReceiver) }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun dismissSafely() {
        if (isFinishing || isDestroyed) return
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lp = window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.cancel(BatteryTrackerApp.AOD_LAUNCH_NOTIFICATION_ID)
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, android.R.anim.fade_out)
        }
    }

    companion object {
        const val EXTRA_AUTO_LAUNCHED = "extra_auto_launched"

        @Volatile
        var isCurrentlyVisible: Boolean = false
    }
}
