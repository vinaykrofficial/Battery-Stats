package com.batterytracker.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.service.ChargingService
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ChargingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        if (!ThemeManager.isAutoTrackEnabled(appContext)) return

        when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> {
                ChargingService.start(appContext, forceNew = true)
            }
            Intent.ACTION_POWER_DISCONNECTED -> {
                val stopIntent = Intent(appContext, ChargingService::class.java).apply {
                    action = ChargingService.ACTION_STOP_CHARGING
                }
                try {
                    appContext.startService(stopIntent)
                } catch (_: Exception) {
                    finalizeActiveSessionAsync(appContext)
                }
            }
        }
    }

    private fun finalizeActiveSessionAsync(context: Context) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = ChargeDatabase.getInstance(context)
                val repo = ChargeRepository(db.chargeSessionDao())
                val active = repo.getActiveSession()
                if (active != null) {
                    repo.update(
                        active.copy(
                            endTime = System.currentTimeMillis(),
                            endPercent = BatteryUtils.getCurrentBatteryPercent(context)
                        )
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
