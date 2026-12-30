package com.batterytracker.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.batterytracker.data.repository.BatterySessionReconciler
import com.batterytracker.utils.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Periodic OS JobScheduler failsafe that reconciles missed plug/unplug events and ensures
 * the Battery Monitor recovers cleanly if an OEM aggressively kills background services.
 */
class ChargingWatchdogJobService : JobService() {

    private var workJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        workJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                BatterySessionReconciler.reconcileCurrentPowerState(applicationContext)
                if (ThemeManager.isAutoTrackEnabled(applicationContext)) {
                    ChargingService.startMonitorSafely(applicationContext)
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        workJob?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 4102

        fun schedule(context: Context) {
            val appCtx = context.applicationContext
            val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val existing = scheduler.getPendingJob(JOB_ID)
            if (existing != null) return

            val component = ComponentName(appCtx, ChargingWatchdogJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setPeriodic(15L * 60_000L)
                .setPersisted(true)
                .build()
            runCatching { scheduler.schedule(info) }
        }
    }
}
