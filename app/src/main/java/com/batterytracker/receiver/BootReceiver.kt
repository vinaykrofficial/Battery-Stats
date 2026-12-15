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

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val appContext = context.applicationContext
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = ChargeDatabase.getInstance(appContext)
                val repo = ChargeRepository(db.chargeSessionDao())
                val active = repo.getActiveSession()
                if (active != null && !BatteryUtils.isCharging(appContext)) {
                    repo.update(
                        active.copy(
                            endTime = System.currentTimeMillis(),
                            endPercent = BatteryUtils.getCurrentBatteryPercent(appContext)
                        )
                    )
                } else if (BatteryUtils.isCharging(appContext) && ThemeManager.isAutoTrackEnabled(appContext)) {
                    ChargingService.start(appContext, forceNew = false)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
