package com.batterytracker.sync

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.repository.ChargeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SyncProvider(val key: String, val displayName: String, val packageName: String?) {
    GOOGLE_DRIVE("gdrive", "Google Drive", "com.google.android.apps.docs"),
    ONEDRIVE("onedrive", "OneDrive", "com.microsoft.skydrive"),
    LOCAL("local", "Local Phone", null)
}

data class BackupPayload(
    val exportedAt: Long,
    val sessions: List<ChargeSession>,
    val telemetryPoints: List<ChargeTelemetryPoint>
)

data class SyncResult(
    val sessionCount: Int,
    val telemetryCount: Int,
    val timestampMs: Long
)

object SyncBackupManager {

    private const val PREFS_NAME = "battery_tracker_sync_prefs"
    private const val KEY_URI_PREFIX = "sync_uri_"
    private const val KEY_LAST_SYNC_PREFIX = "last_sync_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getLinkedUri(context: Context, provider: SyncProvider): Uri? {
        val raw = prefs(context).getString(KEY_URI_PREFIX + provider.key, null) ?: return null
        return runCatching { Uri.parse(raw) }.getOrNull()
    }

    fun saveLinkedUri(context: Context, provider: SyncProvider, uri: Uri) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: Exception) {
            // Some temporary document URIs do not support persistable permissions; still store URI for current session
        }
        prefs(context).edit().putString(KEY_URI_PREFIX + provider.key, uri.toString()).apply()
    }

    fun clearLinkedUri(context: Context, provider: SyncProvider) {
        prefs(context).edit()
            .remove(KEY_URI_PREFIX + provider.key)
            .remove(KEY_LAST_SYNC_PREFIX + provider.key)
            .apply()
    }

    fun getLastSyncTime(context: Context, provider: SyncProvider): Long =
        prefs(context).getLong(KEY_LAST_SYNC_PREFIX + provider.key, 0L)

    fun formatLastSync(timestampMs: Long): String {
        if (timestampMs <= 0L) return "Not synced yet"
        val sdf = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())
        return "Synced • ${sdf.format(Date(timestampMs))}"
    }

    fun isProviderAppInstalled(context: Context, provider: SyncProvider): Boolean {
        val pkg = provider.packageName ?: return true
        return try {
            context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun defaultBackupFilename(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return "BatteryStats_Backup_${sdf.format(Date())}.json"
    }

    fun serializeBackupJson(
        sessions: List<ChargeSession>,
        telemetry: List<ChargeTelemetryPoint>,
        exportedAtMs: Long = System.currentTimeMillis()
    ): String {
        val root = JSONObject().apply {
            put("app", "BatteryTracker")
            put("schemaVersion", 1)
            put("exportedAt", exportedAtMs)
        }

        val sessionsArray = JSONArray()
        sessions.forEach { s ->
            sessionsArray.put(JSONObject().apply {
                put("id", s.id)
                put("startTime", s.startTime)
                if (s.endTime != null) put("endTime", s.endTime) else put("endTime", JSONObject.NULL)
                put("startPercent", s.startPercent)
                if (s.endPercent != null) put("endPercent", s.endPercent) else put("endPercent", JSONObject.NULL)
                put("date", s.date)
                put("chargeType", s.chargeType)
            })
        }
        root.put("sessions", sessionsArray)

        val telemetryArray = JSONArray()
        telemetry.forEach { t ->
            telemetryArray.put(JSONObject().apply {
                put("sessionId", t.sessionId)
                put("date", t.date)
                put("timestamp", t.timestamp)
                put("batteryPercent", t.batteryPercent)
                put("currentMa", t.currentMa)
                put("voltageMv", t.voltageMv)
                put("powerWatts", t.powerWatts.toDouble())
                put("temperatureC", t.temperatureC.toDouble())
                put("detectedProtocol", t.detectedProtocol)
            })
        }
        root.put("telemetryPoints", telemetryArray)
        return root.toString(2)
    }

    fun parseBackupJson(jsonText: String): BackupPayload {
        val root = JSONObject(jsonText)
        val exportedAt = root.optLong("exportedAt", 0L)

        val sessions = mutableListOf<ChargeSession>()
        val sessionsArr = root.optJSONArray("sessions") ?: JSONArray()
        for (i in 0 until sessionsArr.length()) {
            val o = sessionsArr.getJSONObject(i)
            sessions += ChargeSession(
                id = o.optLong("id", 0L),
                startTime = o.getLong("startTime"),
                endTime = if (o.isNull("endTime")) null else o.optLong("endTime"),
                startPercent = o.getInt("startPercent"),
                endPercent = if (o.isNull("endPercent")) null else o.optInt("endPercent"),
                date = o.getString("date"),
                chargeType = o.optString("chargeType", "AC")
            )
        }

        val telemetry = mutableListOf<ChargeTelemetryPoint>()
        val telArr = root.optJSONArray("telemetryPoints") ?: JSONArray()
        for (i in 0 until telArr.length()) {
            val o = telArr.getJSONObject(i)
            telemetry += ChargeTelemetryPoint(
                id = 0L,
                sessionId = o.getLong("sessionId"),
                date = o.getString("date"),
                timestamp = o.getLong("timestamp"),
                batteryPercent = o.getInt("batteryPercent"),
                currentMa = o.getInt("currentMa"),
                voltageMv = o.getInt("voltageMv"),
                powerWatts = o.optDouble("powerWatts", 0.0).toFloat(),
                temperatureC = o.optDouble("temperatureC", 0.0).toFloat(),
                detectedProtocol = o.optString("detectedProtocol", "Unknown")
            )
        }

        return BackupPayload(exportedAt, sessions, telemetry)
    }

    suspend fun syncToUri(
        context: Context,
        provider: SyncProvider,
        uri: Uri,
        repository: ChargeRepository
    ): SyncResult = withContext(Dispatchers.IO) {
        val sessions = repository.getAllSessionsOnce()
        val telemetry = repository.getAllTelemetryOnce()
        val now = System.currentTimeMillis()
        val payload = serializeBackupJson(sessions, telemetry, now)

        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: context.contentResolver.openOutputStream(uri, "w")
            ?: throw IllegalStateException("Cannot write to selected ${provider.displayName} file")

        stream.use { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
            out.flush()
        }

        prefs(context).edit().putLong(KEY_LAST_SYNC_PREFIX + provider.key, now).apply()
        SyncResult(sessions.size, telemetry.size, now)
    }

    suspend fun restoreFromUri(
        context: Context,
        uri: Uri,
        repository: ChargeRepository
    ): SyncResult = withContext(Dispatchers.IO) {
        val jsonText = context.contentResolver.openInputStream(uri)?.use {
            it.bufferedReader(Charsets.UTF_8).readText()
        } ?: throw IllegalStateException("Cannot read selected backup file")

        val payload = parseBackupJson(jsonText)
        val existingSessions = repository.getAllSessionsOnce()
        val existingByStart = existingSessions.associateBy { it.startTime }

        val idMap = mutableMapOf<Long, Long>()
        var importedSessions = 0
        var importedTelemetry = 0

        payload.sessions.forEach { s ->
            val existing = existingByStart[s.startTime]
            val targetId = if (existing != null) {
                existing.id
            } else {
                importedSessions++
                repository.insert(s.copy(id = 0L))
            }
            if (s.id > 0L) {
                idMap[s.id] = targetId
            }
        }

        val existingTelemetryKeys = repository.getAllTelemetryOnce()
            .map { "${it.sessionId}:${it.timestamp}:${it.batteryPercent}" }
            .toHashSet()

        payload.telemetryPoints.forEach { t ->
            val mappedSessionId = idMap[t.sessionId] ?: t.sessionId
            val key = "$mappedSessionId:${t.timestamp}:${t.batteryPercent}"
            if (mappedSessionId > 0L && !existingTelemetryKeys.contains(key)) {
                repository.insertTelemetry(t.copy(id = 0L, sessionId = mappedSessionId))
                importedTelemetry++
            }
        }

        SyncResult(importedSessions, importedTelemetry, System.currentTimeMillis())
    }
}
