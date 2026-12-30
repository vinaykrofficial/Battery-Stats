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

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val appContext = context.applicationContext
        ChargingWatchdogJobService.schedule(appContext)
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                BatterySessionReconciler.reconcileCurrentPowerState(appContext)
                if (ThemeManager.isAutoTrackEnabled(appContext)) {
                    ChargingService.startMonitorSafely(appContext, forceNewCharge = false)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
