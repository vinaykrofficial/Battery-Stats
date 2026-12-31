package com.batterytracker.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.service.dreams.DreamService
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.ui.aod.BatteryAodView
import com.batterytracker.utils.ChargingTechDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android Screen Saver (DreamService) rendering BatteryTracker's pure #000000 AMOLED
 * Charging Always-On Display while docked or charging. Auto-finishes on charger disconnect.
 */
class BatteryAodDreamService : DreamService() {

    private var aodView: BatteryAodView? = null
    private val dreamScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var tickJob: Job? = null
    private var receiverRegistered = false
    private var activeStartMs = 0L
    private var hadChargingInDream = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_POWER_DISCONNECTED) {
                if (hadChargingInDream) {
                    finish()
                    return
                }
            }
            val telemetry = ChargingTechDetector.readLiveTelemetry(applicationContext, intent)
            if (telemetry.isCharging) {
                hadChargingInDream = true
            } else if (hadChargingInDream) {
                finish()
                return
            }
            aodView?.updateTelemetry(telemetry, activeStartMs)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        isScreenBright = false

        val view = BatteryAodView(this).apply {
            isClickable = true
            isFocusable = true
        }
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                aodView?.flashExitHint()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                finish()
                return true
            }
        })
        view.setOnTouchListener { v, event ->
            detector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            true
        }
        aodView = view
        setContentView(view)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        hadChargingInDream = false
        aodView?.startPixelShift()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(
            this,
            batteryReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true

        tickJob?.cancel()
        tickJob = dreamScope.launch {
            while (isActive) {
                activeStartMs = withContext(Dispatchers.IO) {
                    runCatching {
                        ChargeDatabase.getInstance(applicationContext)
                            .chargeSessionDao()
                            .getActiveSession()
                            ?.startTime ?: 0L
                    }.getOrDefault(0L)
                }
                val t = ChargingTechDetector.readLiveTelemetry(applicationContext)
                if (t.isCharging) hadChargingInDream = true
                aodView?.updateTelemetry(t, activeStartMs)
                delay(5_000L)
            }
        }
    }

    override fun onDreamingStopped() {
        tickJob?.cancel()
        tickJob = null
        aodView?.stopPixelShift()
        if (receiverRegistered) {
            runCatching { unregisterReceiver(batteryReceiver) }
            receiverRegistered = false
        }
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        dreamScope.cancel()
        aodView = null
        super.onDetachedFromWindow()
    }
}
