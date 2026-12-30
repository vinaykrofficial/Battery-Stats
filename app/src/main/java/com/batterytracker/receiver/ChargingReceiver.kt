package com.batterytracker.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.batterytracker.data.repository.BatterySessionReconciler
import com.batterytracker.service.ChargingService
import com.batterytracker.service.ChargingWatchdogJobService
import com.batterytracker.utils.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ChargingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        if (!ThemeManager.isAutoTrackEnabled(appContext)) return

        val action = intent.action ?: return
        if (action != Intent.ACTION_POWER_CONNECTED && action != Intent.ACTION_POWER_DISCONNECTED) {
            return
        }

        ChargingWatchdogJobService.schedule(appContext)
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (action == Intent.ACTION_POWER_CONNECTED) {
                    BatterySessionReconciler.ensureChargingSessionStarted(appContext, forceNew = false)
                    ChargingService.startMonitorSafely(
                        appContext,
                        forceNewCharge = false,
                        triggerPlugPopup = true
                    )
                } else {
                    BatterySessionReconciler.finalizeChargingAndStartDischarge(appContext)
                    ChargingService.startMonitorSafely(appContext, forceNewCharge = false)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
