package com.batterytracker.ui.aod

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.utils.ChargingTechDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manual / In-app full-screen pure AMOLED Charging AOD view (dimmed OLED, pixel shift, double-tap to close).
 */
class ChargingAodActivity : AppCompatActivity() {

    private lateinit var aodView: BatteryAodView
    private var receiverRegistered = false
    private var activeStartMs = 0L

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val t = ChargingTechDetector.readLiveTelemetry(this@ChargingAodActivity, intent)
            aodView.updateTelemetry(t, activeStartMs)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lp = window.attributes
        lp.screenBrightness = 0.08f
        window.attributes = lp

        aodView = BatteryAodView(this)
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                finish()
                return true
            }
        })
        aodView.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            true
        }
        setContentView(aodView)
        enterImmersiveMode()
    }

    private fun enterImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onResume() {
        super.onResume()
        aodView.startPixelShift()
        ContextCompat.registerReceiver(
            this,
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true

        lifecycleScope.launch {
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
                aodView.updateTelemetry(t, activeStartMs)
                delay(5_000L)
            }
        }
    }

    override fun onPause() {
        aodView.stopPixelShift()
        if (receiverRegistered) {
            runCatching { unregisterReceiver(batteryReceiver) }
            receiverRegistered = false
        }
        super.onPause()
    }
}
