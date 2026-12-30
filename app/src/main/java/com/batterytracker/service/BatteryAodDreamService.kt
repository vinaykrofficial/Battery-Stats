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
 * Charging Always-On Display while docked or charging.
 */
class BatteryAodDreamService : DreamService() {

    private var aodView: BatteryAodView? = null
    private val dreamScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var tickJob: Job? = null
    private var receiverRegistered = false
    private var activeStartMs = 0L

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val telemetry = ChargingTechDetector.readLiveTelemetry(applicationContext, intent)
            aodView?.updateTelemetry(telemetry, activeStartMs)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        isScreenBright = false

        val view = BatteryAodView(this)
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                finish()
                return true
            }
        })
        view.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            true
        }
        aodView = view
        setContentView(view)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        aodView?.startPixelShift()

        ContextCompat.registerReceiver(
            this,
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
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
                aodView?.updateTelemetry(t, activeStartMs)
                delay(5_000L)
            }
        }
    }

    override fun onDreamingStopped() {
        tickJob?.cancel()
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
