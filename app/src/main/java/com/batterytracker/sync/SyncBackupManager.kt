package com.batterytracker.sync

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.data.db.DischargeSession
import com.batterytracker.data.repository.ChargeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
    val telemetryPoints: List<ChargeTelemetryPoint>,
    val dischargeSessions: List<DischargeSession> = emptyList(),
    val dischargeSamples: List<DischargeSample> = emptyList(),
    val careRecords: List<DailyCareRecord> = emptyList()
) {
    val totalRecordCount: Int
        get() = sessions.size + telemetryPoints.size + dischargeSessions.size + dischargeSamples.size + careRecords.size

    fun isEmpty(): Boolean = totalRecordCount == 0
}

class BackupValidationException(message: String) : IllegalStateException(message)

data class SyncResult(
    val sessionCount: Int,
    val telemetryCount: Int,
    val timestampMs: Long,
    val remotePath: String = "",
    val accountEmail: String = "",
    val dischargeCount: Int = 0,
    val careRecordCount: Int = 0
)

object SyncBackupManager {

    private const val PREFS_NAME = "battery_tracker_sync_prefs"
    private const val KEY_URI_PREFIX = "sync_uri_"
    private const val KEY_LAST_SYNC_PREFIX = "last_sync_"
    private const val KEY_LAST_ACCOUNT_PREFIX = "last_account_"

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

    fun getLastSyncAccount(context: Context, provider: SyncProvider): String =
        prefs(context).getString(KEY_LAST_ACCOUNT_PREFIX + provider.key, "").orEmpty()

    fun recordLastSync(
        context: Context,
        provider: SyncProvider,
        timestampMs: Long,
        accountEmail: String = ""
    ) {
        prefs(context).edit()
            .putLong(KEY_LAST_SYNC_PREFIX + provider.key, timestampMs)
            .apply {
                if (accountEmail.isNotBlank()) {
                    putString(KEY_LAST_ACCOUNT_PREFIX + provider.key, accountEmail)
                }
            }
            .apply()
    }

    fun clearCloudHistory(context: Context, provider: SyncProvider) {
        prefs(context).edit()
            .remove(KEY_LAST_SYNC_PREFIX + provider.key)
            .remove(KEY_LAST_ACCOUNT_PREFIX + provider.key)
            .apply()
    }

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
            put("schemaVersion", 2)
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
        root.put("dischargeSessions", JSONArray())
        root.put("dischargeSamples", JSONArray())
        root.put("careRecords", JSONArray())
        return root.toString(2)
    }

    fun serializeBackupJson(
        sessions: List<ChargeSession>,
        telemetry: List<ChargeTelemetryPoint>,
        discharges: List<DischargeSession>,
        samples: List<DischargeSample>,
        careRecords: List<DailyCareRecord>,
        exportedAtMs: Long = System.currentTimeMillis()
    ): String {
        val root = JSONObject(serializeBackupJson(sessions, telemetry, exportedAtMs))
        val dischargeArray = JSONArray()
        discharges.forEach { d ->
            dischargeArray.put(JSONObject().apply {
                put("id", d.id)
                put("startTime", d.startTime)
                put("endTime", d.endTime ?: JSONObject.NULL)
                put("startPercent", d.startPercent)
                put("endPercent", d.endPercent ?: JSONObject.NULL)
                put("startChargeUah", d.startChargeUah)
                put("endChargeUah", d.endChargeUah)
                put("screenOnMs", d.screenOnMs)
                put("screenOffMs", d.screenOffMs)
                put("deepSleepMs", d.deepSleepMs)
                put("wifiScreenOnMs", d.wifiScreenOnMs)
                put("wifiScreenOffMs", d.wifiScreenOffMs)
                put("mobileScreenOnMs", d.mobileScreenOnMs)
                put("mobileScreenOffMs", d.mobileScreenOffMs)
                put("fromFull", d.fromFull)
                put("date", d.date)
            })
        }
        root.put("dischargeSessions", dischargeArray)

        val sampleArray = JSONArray()
        samples.forEach { s ->
            sampleArray.put(JSONObject().apply {
                put("dischargeSessionId", s.dischargeSessionId)
                put("timestamp", s.timestamp)
                put("batteryPercent", s.batteryPercent)
                put("isScreenOn", s.isScreenOn)
            })
        }
        root.put("dischargeSamples", sampleArray)

        val careArray = JSONArray()
        careRecords.forEach { record ->
            careArray.put(JSONObject().apply {
                put("date", record.date)
                put("timeAt100Ms", record.timeAt100Ms)
                put("minPercentSeen", record.minPercentSeen)
                put("maxTempC", record.maxTempC.toDouble())
            })
        }
        root.put("careRecords", careArray)
        return root.toString(2)
    }

    fun parseBackupJson(jsonText: String): BackupPayload {
        if (jsonText.isBlank()) {
            throw BackupValidationException("Backup file is empty. Existing data on your device was kept untouched.")
        }
        val root = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            throw BackupValidationException("Backup file is corrupted or not valid JSON. Existing data was not modified.")
        }

        val appTag = root.optString("app", "")
        if (appTag.isNotEmpty() && appTag != "BatteryTracker") {
            throw BackupValidationException("Selected file is not a BatteryTracker backup.")
        }
        val hasKnownSection = root.has("sessions") ||
            root.has("telemetryPoints") ||
            root.has("dischargeSessions") ||
            root.has("dischargeSamples") ||
            root.has("careRecords")
        if (!hasKnownSection) {
            throw BackupValidationException("Selected JSON file does not contain BatteryTracker backup data.")
        }

        val exportedAt = root.optLong("exportedAt", 0L)

        try {
            val sessions = mutableListOf<ChargeSession>()
            val sessionsArr = root.optJSONArray("sessions") ?: JSONArray()
            for (i in 0 until sessionsArr.length()) {
                val o = sessionsArr.getJSONObject(i)
                val startTime = o.getLong("startTime")
                val startPct = o.getInt("startPercent")
                val endPct = if (o.isNull("endPercent")) null else o.optInt("endPercent")
                val date = o.getString("date")
                if (startTime <= 0L || date.isBlank() || startPct !in 0..100 || (endPct != null && endPct !in 0..100)) {
                    throw BackupValidationException("Backup contains invalid charge session values.")
                }
                sessions += ChargeSession(
                    id = o.optLong("id", 0L),
                    startTime = startTime,
                    endTime = if (o.isNull("endTime")) null else o.optLong("endTime"),
                    startPercent = startPct,
                    endPercent = endPct,
                    date = date,
                    chargeType = o.optString("chargeType", "AC")
                )
            }

            val telemetry = mutableListOf<ChargeTelemetryPoint>()
            val telArr = root.optJSONArray("telemetryPoints") ?: JSONArray()
            for (i in 0 until telArr.length()) {
                val o = telArr.getJSONObject(i)
                val pct = o.getInt("batteryPercent")
                val ts = o.getLong("timestamp")
                val date = o.getString("date")
                if (ts <= 0L || date.isBlank() || pct !in 0..100) {
                    throw BackupValidationException("Backup contains invalid telemetry point values.")
                }
                telemetry += ChargeTelemetryPoint(
                    id = 0L,
                    sessionId = o.getLong("sessionId"),
                    date = date,
                    timestamp = ts,
                    batteryPercent = pct,
                    currentMa = o.getInt("currentMa"),
                    voltageMv = o.getInt("voltageMv"),
                    powerWatts = o.optDouble("powerWatts", 0.0).toFloat(),
                    temperatureC = o.optDouble("temperatureC", 0.0).toFloat(),
                    detectedProtocol = o.optString("detectedProtocol", "Unknown")
                )
            }

            val discharges = mutableListOf<DischargeSession>()
            val dischargeArray = root.optJSONArray("dischargeSessions") ?: JSONArray()
            for (i in 0 until dischargeArray.length()) {
                val o = dischargeArray.getJSONObject(i)
                val startTime = o.getLong("startTime")
                val startPct = o.getInt("startPercent")
                val endPct = if (o.isNull("endPercent")) null else o.optInt("endPercent")
                val date = o.getString("date")
                if (startTime <= 0L || date.isBlank() || startPct !in 0..100 || (endPct != null && endPct !in 0..100)) {
                    throw BackupValidationException("Backup contains invalid discharge session values.")
                }
                discharges += DischargeSession(
                    id = o.optLong("id", 0L),
                    startTime = startTime,
                    endTime = if (o.isNull("endTime")) null else o.optLong("endTime"),
                    startPercent = startPct,
                    endPercent = endPct,
                    startChargeUah = o.optLong("startChargeUah", 0L),
                    endChargeUah = o.optLong("endChargeUah", 0L),
                    screenOnMs = o.optLong("screenOnMs", 0L),
                    screenOffMs = o.optLong("screenOffMs", 0L),
                    deepSleepMs = o.optLong("deepSleepMs", 0L),
                    wifiScreenOnMs = o.optLong("wifiScreenOnMs", 0L),
                    wifiScreenOffMs = o.optLong("wifiScreenOffMs", 0L),
                    mobileScreenOnMs = o.optLong("mobileScreenOnMs", 0L),
                    mobileScreenOffMs = o.optLong("mobileScreenOffMs", 0L),
                    fromFull = o.optBoolean("fromFull", false),
                    date = date
                )
            }

            val samples = mutableListOf<DischargeSample>()
            val sampleArray = root.optJSONArray("dischargeSamples") ?: JSONArray()
            for (i in 0 until sampleArray.length()) {
                val o = sampleArray.getJSONObject(i)
                val ts = o.getLong("timestamp")
                val pct = o.getInt("batteryPercent")
                if (ts <= 0L || pct !in 0..100) {
                    throw BackupValidationException("Backup contains invalid discharge sample values.")
                }
                samples += DischargeSample(
                    id = 0L,
                    dischargeSessionId = o.getLong("dischargeSessionId"),
                    timestamp = ts,
                    batteryPercent = pct,
                    isScreenOn = o.optBoolean("isScreenOn", false)
                )
            }

            val careRecords = mutableListOf<DailyCareRecord>()
            val careArray = root.optJSONArray("careRecords") ?: JSONArray()
            for (i in 0 until careArray.length()) {
                val o = careArray.getJSONObject(i)
                val date = o.getString("date")
                if (date.isBlank()) {
                    throw BackupValidationException("Backup contains invalid daily care record date.")
                }
                careRecords += DailyCareRecord(
                    date = date,
                    timeAt100Ms = o.optLong("timeAt100Ms", 0L),
                    minPercentSeen = o.optInt("minPercentSeen", 100),
                    maxTempC = o.optDouble("maxTempC", 0.0).toFloat()
                )
            }

            return BackupPayload(exportedAt, sessions, telemetry, discharges, samples, careRecords)
        } catch (e: BackupValidationException) {
            throw e
        } catch (e: Exception) {
            throw BackupValidationException("Backup file has corrupted or missing required fields. Existing data was not modified.")
        }
    }

    suspend fun syncToGoogleDrive(
        context: Context,
        repository: ChargeRepository,
        accessToken: String,
        accountEmail: String,
        onProgress: (String) -> Unit = {}
    ): SyncResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        onProgress("Preparing battery history backup...")
        val payload = buildBackupSnapshot(repository, now)
        val uploaded = GoogleDriveApiClient.uploadBackup(
            accessToken = accessToken,
            jsonText = payload.json,
            onProgress = onProgress
        )
        recordLastSync(context, SyncProvider.GOOGLE_DRIVE, now, accountEmail)
        SyncResult(
            sessionCount = payload.sessions,
            telemetryCount = payload.telemetry,
            timestampMs = now,
            remotePath = uploaded.remotePath,
            accountEmail = accountEmail,
            dischargeCount = payload.discharges,
            careRecordCount = payload.careRecords
        )
    }

    suspend fun syncToOneDrive(
        context: Context,
        repository: ChargeRepository,
        accessToken: String,
        accountEmail: String
    ): SyncResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val payload = buildBackupSnapshot(repository, now)
        val uploaded = OneDriveApiClient.uploadBackup(accessToken, payload.json)
        recordLastSync(context, SyncProvider.ONEDRIVE, now, accountEmail)
        SyncResult(
            sessionCount = payload.sessions,
            telemetryCount = payload.telemetry,
            timestampMs = now,
            remotePath = uploaded.remotePath,
            accountEmail = accountEmail,
            dischargeCount = payload.discharges,
            careRecordCount = payload.careRecords
        )
    }

    suspend fun restoreFromGoogleDrive(
        accessToken: String,
        repository: ChargeRepository,
        onProgress: (String) -> Unit = {}
    ): SyncResult = withContext(Dispatchers.IO) {
        val jsonText = GoogleDriveApiClient.downloadLatestBackup(
            accessToken = accessToken,
            onProgress = onProgress
        )
        restoreFromJsonText(jsonText, repository, onProgress)
    }

    suspend fun restoreFromOneDrive(
        accessToken: String,
        repository: ChargeRepository
    ): SyncResult = withContext(Dispatchers.IO) {
        val jsonText = OneDriveApiClient.downloadLatestBackup(accessToken)
        restoreFromJsonText(jsonText, repository)
    }

    /**
     * Saves JSON directly to Downloads/BatteryTracker without launching Android's file manager.
     */
    suspend fun syncToLocalDownloads(
        context: Context,
        repository: ChargeRepository
    ): SyncResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val (sessions, telemetry, payload) = buildSerializedBackup(repository, now)
        val fileName = defaultBackupFilename()
        val displayPath: String

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/BatteryTracker")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create local backup file in Downloads")
            resolver.openOutputStream(itemUri)?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: throw IllegalStateException("Could not write local backup stream")

            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            displayPath = "Downloads/BatteryTracker/$fileName"
        } else {
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            val folder = File(baseDir, "BatteryTracker").apply { mkdirs() }
            val target = File(folder, fileName)
            target.writeText(payload, Charsets.UTF_8)
            displayPath = target.absolutePath
        }

        recordLastSync(context, SyncProvider.LOCAL, now)
        SyncResult(sessions, telemetry, now, displayPath)
    }

    suspend fun syncToUri(
        context: Context,
        provider: SyncProvider,
        uri: Uri,
        repository: ChargeRepository
    ): SyncResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val (sessions, telemetry, payload) = buildSerializedBackup(repository, now)

        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: context.contentResolver.openOutputStream(uri, "w")
            ?: throw IllegalStateException("Cannot write to selected ${provider.displayName} file")

        stream.use { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
            out.flush()
        }

        recordLastSync(context, provider, now)
        SyncResult(sessions, telemetry, now)
    }

    suspend fun restoreFromUri(
        context: Context,
        uri: Uri,
        repository: ChargeRepository
    ): SyncResult = withContext(Dispatchers.IO) {
        val jsonText = context.contentResolver.openInputStream(uri)?.use {
            it.bufferedReader(Charsets.UTF_8).readText()
        } ?: throw IllegalStateException("Cannot read selected backup file")
        restoreFromJsonText(jsonText, repository)
    }

    private data class SerializedBackupSnapshot(
        val sessions: Int,
        val telemetry: Int,
        val discharges: Int,
        val careRecords: Int,
        val json: String
    )

    private suspend fun buildBackupSnapshot(
        repository: ChargeRepository,
        nowMs: Long
    ): SerializedBackupSnapshot {
        val sessions = repository.getAllSessionsOnce()
        val telemetry = repository.getAllTelemetryOnce()
        val discharges = repository.getAllDischargeSessionsOnce()
        val samples = repository.getAllDischargeSamplesOnce()
        val careRecords = repository.getAllCareRecordsOnce()
        val json = serializeBackupJson(sessions, telemetry, discharges, samples, careRecords, nowMs)
        return SerializedBackupSnapshot(
            sessions = sessions.size,
            telemetry = telemetry.size,
            discharges = discharges.size,
            careRecords = careRecords.size,
            json = json
        )
    }

    private suspend fun buildSerializedBackup(
        repository: ChargeRepository,
        nowMs: Long
    ): Triple<Int, Int, String> {
        val snap = buildBackupSnapshot(repository, nowMs)
        return Triple(snap.sessions, snap.telemetry, snap.json)
    }

    internal suspend fun restoreFromJsonText(
        jsonText: String,
        repository: ChargeRepository,
        onProgress: (String) -> Unit = {}
    ): SyncResult = withContext(Dispatchers.IO) {
        onProgress("Validating backup integrity...")
        val payload = parseBackupJson(jsonText)
        if (payload.isEmpty()) {
            throw BackupValidationException(
                "Backup file contains no battery records to restore. Existing device data was kept untouched."
            )
        }

        onProgress("Restoring ${payload.sessions.size} charge sessions atomically...")
        repository.runInTransaction {
            val existingSessions = repository.getAllSessionsOnce()
            val existingByStart = existingSessions.associateBy { it.startTime }.toMutableMap()

            val idMap = mutableMapOf<Long, Long>()
            var importedSessions = 0
            var importedTelemetry = 0
            var importedDischarges = 0
            var importedCareRecords = 0

            payload.sessions.forEach { s ->
                val targetId = existingByStart[s.startTime]?.id ?: run {
                    importedSessions++
                    repository.insert(s.copy(id = 0L)).also { insertedId ->
                        existingByStart[s.startTime] = s.copy(id = insertedId)
                    }
                }
                if (s.id > 0L) {
                    idMap[s.id] = targetId
                }
            }

            val existingTelemetryKeys = repository.getAllTelemetryOnce()
                .map { "${it.sessionId}:${it.timestamp}:${it.batteryPercent}" }
                .toMutableSet()

            payload.telemetryPoints.forEach { t ->
                val mappedSessionId = idMap[t.sessionId] ?: t.sessionId
                val key = "$mappedSessionId:${t.timestamp}:${t.batteryPercent}"
                if (mappedSessionId > 0L && existingTelemetryKeys.add(key)) {
                    repository.insertTelemetry(t.copy(id = 0L, sessionId = mappedSessionId))
                    importedTelemetry++
                }
            }

            val existingDischargesByStart =
                repository.getAllDischargeSessionsOnce().associateBy { it.startTime }.toMutableMap()
            val dischargeIdMap = mutableMapOf<Long, Long>()
            payload.dischargeSessions.forEach { discharge ->
                val targetId = existingDischargesByStart[discharge.startTime]?.id ?: run {
                    importedDischarges++
                    repository.insertDischarge(discharge.copy(id = 0L)).also { insertedId ->
                        existingDischargesByStart[discharge.startTime] = discharge.copy(id = insertedId)
                    }
                }
                if (discharge.id > 0L) dischargeIdMap[discharge.id] = targetId
            }

            val existingSampleKeys = repository.getAllDischargeSamplesOnce()
                .map { "${it.dischargeSessionId}:${it.timestamp}:${it.batteryPercent}:${it.isScreenOn}" }
                .toMutableSet()
            payload.dischargeSamples.forEach { sample ->
                val mappedId = dischargeIdMap[sample.dischargeSessionId] ?: sample.dischargeSessionId
                val key = "$mappedId:${sample.timestamp}:${sample.batteryPercent}:${sample.isScreenOn}"
                if (mappedId > 0L && existingSampleKeys.add(key)) {
                    repository.insertDischargeSample(sample.copy(id = 0L, dischargeSessionId = mappedId))
                }
            }

            payload.careRecords.forEach { record ->
                if (repository.getCareRecord(record.date) == null) {
                    repository.upsertCareRecord(record)
                    importedCareRecords++
                }
            }

            SyncResult(
                sessionCount = importedSessions,
                telemetryCount = importedTelemetry,
                timestampMs = System.currentTimeMillis(),
                dischargeCount = importedDischarges,
                careRecordCount = importedCareRecords
            )
        }
    }
}
