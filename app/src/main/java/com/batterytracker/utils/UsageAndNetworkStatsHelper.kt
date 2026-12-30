package com.batterytracker.utils

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Process
import com.batterytracker.data.db.DischargeSession
import java.util.Locale
import kotlin.math.roundToInt

data class AppDrainItem(
    val packageName: String,
    val appName: String,
    val foregroundMs: Long,
    val sharePercent: Float,
    val estimatedMah: Int
)

data class NetworkUsageSinceUnplug(
    val hasAccess: Boolean,
    val wifiBytes: Long,
    val mobileBytes: Long
)

data class DrainSummary(
    val screenOnMs: Long,
    val screenOffMs: Long,
    val totalMs: Long,
    val deepSleepMs: Long,
    val deepSleepPercentOfOff: Int,
    val batteryUsedPercent: Int,
    val batteryUsedMah: Int,
    val drainScreenOnPctPerHr: Float,
    val drainScreenOnMahPerHr: Float,
    val drainScreenOffPctPerHr: Float,
    val drainScreenOffMahPerHr: Float,
    val projectedScreenOnPerFullChargeMs: Long
)

/**
 * Queries real UsageStatsManager + NetworkStatsManager telemetry (when Usage Access is granted)
 * and computes Screen-On/Off drain, Deep Sleep ratio, and Per-App usage without Pro paywalls.
 */
object UsageAndNetworkStatsHelper {

    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Reads exact OS screen-on duration and per-app foreground time since [startMs].
     */
    fun queryScreenAndAppUsage(
        context: Context,
        startMs: Long,
        endMs: Long,
        totalBatteryUsedMah: Int
    ): Pair<Long?, List<AppDrainItem>> {
        if (!hasUsageAccess(context) || endMs <= startMs) {
            return null to emptyList()
        }

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = runCatching { usm.queryEvents(startMs, endMs) }.getOrNull() ?: return null to emptyList()

        var screenOnTotalMs = 0L
        var screenOnStart = -1L

        val appStartTimes = HashMap<String, Long>()
        val appForegroundMs = HashMap<String, Long>()

        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: ""
            when (event.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> {
                    if (screenOnStart < 0L) screenOnStart = event.timeStamp
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    if (screenOnStart > 0L) {
                        screenOnTotalMs += (event.timeStamp - screenOnStart).coerceAtLeast(0L)
                        screenOnStart = -1L
                    }
                }
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    if (pkg.isNotBlank() && pkg != context.packageName) {
                        appStartTimes[pkg] = event.timeStamp
                    }
                }
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val resumedAt = appStartTimes.remove(pkg)
                    if (resumedAt != null && event.timeStamp > resumedAt) {
                        appForegroundMs[pkg] = (appForegroundMs[pkg] ?: 0L) + (event.timeStamp - resumedAt)
                    }
                }
            }
        }

        if (screenOnStart > 0L && endMs > screenOnStart) {
            screenOnTotalMs += (endMs - screenOnStart)
        }
        appStartTimes.forEach { (pkg, resumedAt) ->
            if (endMs > resumedAt) {
                appForegroundMs[pkg] = (appForegroundMs[pkg] ?: 0L) + (endMs - resumedAt)
            }
        }

        val totalAppMs = appForegroundMs.values.sum().coerceAtLeast(1L)
        val pm = context.packageManager
        val topApps = appForegroundMs.entries
            .filter { it.value >= 10_000L }
            .sortedByDescending { it.value }
            .take(8)
            .map { (pkg, fgMs) ->
                val label = runCatching {
                    val ai = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(ai).toString()
                }.getOrDefault(pkg.substringAfterLast('.'))
                val share = fgMs.toFloat() / totalAppMs.toFloat()
                val estMah = (totalBatteryUsedMah * share).roundToInt()
                AppDrainItem(
                    packageName = pkg,
                    appName = label,
                    foregroundMs = fgMs,
                    sharePercent = share * 100f,
                    estimatedMah = estMah
                )
            }

        return screenOnTotalMs to topApps
    }

    @Suppress("DEPRECATION")
    fun queryNetworkUsageSince(
        context: Context,
        startMs: Long,
        endMs: Long
    ): NetworkUsageSinceUnplug {
        if (!hasUsageAccess(context) || endMs <= startMs) {
            return NetworkUsageSinceUnplug(false, 0L, 0L)
        }
        val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
        val wifiBytes = queryBucketBytes(nsm, ConnectivityManager.TYPE_WIFI, startMs, endMs)
        val mobileBytes = queryBucketBytes(nsm, ConnectivityManager.TYPE_MOBILE, startMs, endMs)
        return NetworkUsageSinceUnplug(true, wifiBytes, mobileBytes)
    }

    @Suppress("DEPRECATION")
    private fun queryBucketBytes(
        nsm: NetworkStatsManager,
        networkType: Int,
        startMs: Long,
        endMs: Long
    ): Long {
        return runCatching {
            val bucket: NetworkStats.Bucket = nsm.querySummaryForDevice(networkType, null, startMs, endMs)
            (bucket.rxBytes + bucket.txBytes).coerceAtLeast(0L)
        }.getOrDefault(0L)
    }

    fun computeDrainSummary(
        session: DischargeSession,
        currentPercent: Int,
        currentChargeUah: Long,
        nominalCapacityMah: Float,
        osScreenOnMs: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): DrainSummary {
        val endT = session.endTime ?: nowMs
        val totalMs = (endT - session.startTime).coerceAtLeast(0L)
        val screenOnMs = when {
            osScreenOnMs != null && osScreenOnMs > 0L -> osScreenOnMs.coerceAtMost(totalMs)
            else -> session.screenOnMs.coerceAtMost(totalMs)
        }
        val screenOffMs = (totalMs - screenOnMs).coerceAtLeast(session.screenOffMs).coerceAtMost(totalMs)
        val deepSleepMs = session.deepSleepMs.coerceIn(0L, screenOffMs)
        val deepSleepPct = if (screenOffMs >= 60_000L) {
            ((deepSleepMs.toFloat() / screenOffMs.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        } else {
            0
        }

        val endPct = session.endPercent ?: currentPercent
        val usedPct = (session.startPercent - endPct).coerceAtLeast(0)
        val capacityMah = nominalCapacityMah.takeIf { it > 500f } ?: 5000f
        val usedMah = if (session.startChargeUah > 0L && currentChargeUah in 1L until session.startChargeUah) {
            ((session.startChargeUah - currentChargeUah) / 1000f).roundToInt()
        } else {
            ((usedPct / 100f) * capacityMah).roundToInt()
        }

        // Partition observed battery drain between Screen-On (~85% active weight vs 12% off weight)
        // when sub-minute breakdown isn't directly split by hardware coulomb counters
        val onHours = screenOnMs / 3_600_000f
        val offHours = screenOffMs / 3_600_000f
        val weightedTotal = (onHours * 1.0f) + (offHours * 0.08f)

        val (pctOnRate, mahOnRate, pctOffRate, mahOffRate) = if (weightedTotal > 0.02f && usedPct > 0) {
            val pctPerWeightedUnit = usedPct / weightedTotal
            val mahPerWeightedUnit = usedMah / weightedTotal
            listOf(
                if (onHours > 0.02f) pctPerWeightedUnit else 0f,
                if (onHours > 0.02f) mahPerWeightedUnit else 0f,
                if (offHours > 0.02f) pctPerWeightedUnit * 0.08f else 0f,
                if (offHours > 0.02f) mahPerWeightedUnit * 0.08f else 0f
            )
        } else {
            listOf(0f, 0f, 0f, 0f)
        }

        val projectedFullMs = if (usedPct >= 3 && screenOnMs > 60_000L) {
            ((100f / usedPct.toFloat()) * screenOnMs).toLong().coerceAtMost(72L * 3_600_000L)
        } else {
            0L
        }

        return DrainSummary(
            screenOnMs = screenOnMs,
            screenOffMs = screenOffMs,
            totalMs = totalMs,
            deepSleepMs = deepSleepMs,
            deepSleepPercentOfOff = deepSleepPct,
            batteryUsedPercent = usedPct,
            batteryUsedMah = usedMah,
            drainScreenOnPctPerHr = pctOnRate,
            drainScreenOnMahPerHr = mahOnRate,
            drainScreenOffPctPerHr = pctOffRate,
            drainScreenOffMahPerHr = mahOffRate,
            projectedScreenOnPerFullChargeMs = projectedFullMs
        )
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1_000_000_000L -> String.format(Locale.getDefault(), "%.1f GB", b / 1_000_000_000.0)
            b >= 1_000_000L -> String.format(Locale.getDefault(), "%.1f MB", b / 1_000_000.0)
            b >= 1_000L -> "${b / 1_000L} KB"
            else -> "$b B"
        }
    }
}
