package com.batterytracker.sync

import com.batterytracker.data.db.BatteryUsageDao
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeSessionDao
import com.batterytracker.data.db.ChargeTelemetryDao
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.data.db.DischargeSession
import com.batterytracker.data.repository.ChargeRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class GoogleDriveSyncTest {

    @After
    fun tearDown() {
        CloudOAuthPkce.resetHttpExecutor()
    }

    @Test
    fun pkceStateAndGoogleAuthorizeUrlValidationWork() {
        val verifier = CloudOAuthPkce.generateCodeVerifier()
        val challenge = CloudOAuthPkce.generateCodeChallenge(verifier)
        val state = CloudOAuthPkce.generateState()

        assertTrue(verifier.length >= 43)
        assertTrue(state.length >= 16)

        val googleUrl = CloudOAuthPkce.buildAuthorizeUrl(
            provider = SyncProvider.GOOGLE_DRIVE,
            clientId = "gdrive-client-id",
            codeChallenge = challenge,
            loginHint = "tester@gmail.com",
            redirectUri = "http://127.0.0.1:41234/callback",
            state = state
        )
        assertTrue(googleUrl.contains("accounts.google.com/o/oauth2/v2/auth"))
        assertTrue(googleUrl.contains("access_type=offline"))
        assertTrue(googleUrl.contains("drive.file"))
        assertTrue(googleUrl.contains("state=$state"))

        val valid = CloudOAuthPkce.extractAuthCodeFromRedirect(
            url = "http://127.0.0.1:41234/callback?code=g_code_1&state=$state",
            expectedRedirectUri = "http://127.0.0.1:41234/callback",
            expectedState = state
        )
        assertEquals("g_code_1", valid?.getOrNull())

        val mismatch = CloudOAuthPkce.extractAuthCodeFromRedirect(
            url = "http://127.0.0.1:41234/callback?code=g_code_1&state=wrong_state",
            expectedRedirectUri = "http://127.0.0.1:41234/callback",
            expectedState = state
        )
        assertTrue(mismatch?.isFailure == true)
        assertTrue(mismatch?.exceptionOrNull()?.message?.contains("state mismatch") == true)

        val cancelled = CloudOAuthPkce.extractAuthCodeFromRedirect(
            url = "http://127.0.0.1:41234/callback?error=access_denied&state=$state",
            expectedRedirectUri = "http://127.0.0.1:41234/callback",
            expectedState = state
        )
        assertTrue(cancelled?.isFailure == true)
        assertEquals("access_denied", cancelled?.exceptionOrNull()?.message)
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildAuthorizeUrlRejectsBlankClientId() {
        CloudOAuthPkce.buildAuthorizeUrl(
            provider = SyncProvider.GOOGLE_DRIVE,
            clientId = "   ",
            codeChallenge = "abc"
        )
    }

    @Test
    fun uploadCreatesFolderOnFirstSyncAndOverwritesExistingFileWithoutDuplicates() = runBlocking {
        val calls = mutableListOf<String>()
        var folderExists = false
        var fileExists = false

        CloudOAuthPkce.httpExecutor = { url, method, _, _, bodyBytes ->
            calls += "$method $url"
            when {
                method == "GET" && url.contains("mimeType%3D%27application%2Fvnd.google-apps.folder%27") -> {
                    if (folderExists) 200 to """{"files":[{"id":"folder_1"}]}"""
                    else 200 to """{"files":[]}"""
                }
                method == "POST" && url.endsWith("/drive/v3/files?fields=id") -> {
                    folderExists = true
                    200 to """{"id":"folder_1"}"""
                }
                method == "GET" && url.contains("BatteryStats_Backup.json") -> {
                    if (fileExists) 200 to """{"files":[{"id":"file_1"}]}"""
                    else 200 to """{"files":[]}"""
                }
                method == "POST" && url.contains("uploadType=multipart") -> {
                    fileExists = true
                    val bodyStr = String(bodyBytes ?: ByteArray(0), Charsets.UTF_8)
                    assertTrue(bodyStr.contains("folder_1"))
                    assertTrue(bodyStr.contains("BatteryTracker"))
                    200 to """{"id":"file_1"}"""
                }
                method == "PATCH" && url.contains("/file_1?uploadType=media") -> {
                    200 to """{"id":"file_1"}"""
                }
                else -> 500 to """{"error":{"message":"Unexpected $method $url"}}"""
            }
        }

        val sampleJson = """{"app":"BatteryTracker","schemaVersion":2,"sessions":[]}"""
        val progressSteps = mutableListOf<String>()
        val first = GoogleDriveApiClient.uploadBackup("tok_1", sampleJson, onProgress = { progressSteps += it })
        assertEquals("file_1", first.fileId)
        assertEquals("My Drive/BatteryTracker/BatteryStats_Backup.json", first.remotePath)
        assertTrue(calls.any { it.startsWith("POST ") && it.endsWith("/drive/v3/files?fields=id") })
        assertTrue(calls.any { it.startsWith("POST ") && it.contains("uploadType=multipart") })
        assertTrue(progressSteps.isNotEmpty())

        calls.clear()
        val second = GoogleDriveApiClient.uploadBackup("tok_1", sampleJson)
        assertEquals("file_1", second.fileId)
        assertFalse(calls.any { it.startsWith("POST ") })
        assertTrue(calls.any { it.startsWith("PATCH ") && it.contains("/file_1?uploadType=media") })
    }

    @Test
    fun downloadAndRestorePreservesAllTablesAndDeduplicates() = runBlocking {
        val repo = createFakeRepository()
        val sourceSessions = listOf(
            ChargeSession(10L, 1_700_000_000_000L, 1_700_003_600_000L, 20, 85, "2026-12-30", "SuperVOOC")
        )
        val sourceTelemetry = listOf(
            ChargeTelemetryPoint(1L, 10L, "2026-12-30", 1_700_001_000_000L, 50, 4100, 4300, 17.6f, 35.0f, "SuperVOOC")
        )
        val sourceDischarges = listOf(
            DischargeSession(3L, 1_700_010_000_000L, 1_700_020_000_000L, 85, 45, 4_000_000L, 2_100_000L, 3_000_000L, 5_000_000L, 4_000_000L, 0, 0, 0, 0, false, "2026-12-30")
        )
        val sourceSamples = listOf(
            DischargeSample(2L, 3L, 1_700_015_000_000L, 65, true)
        )
        val sourceCare = listOf(
            DailyCareRecord("2026-12-30", 120_000L, 20, 36.2f)
        )
        val backupJson = SyncBackupManager.serializeBackupJson(
            sourceSessions, sourceTelemetry, sourceDischarges, sourceSamples, sourceCare, 1_700_030_000_000L
        )

        CloudOAuthPkce.httpExecutor = { url, method, _, _, _ ->
            when {
                method == "GET" && url.contains("mimeType%3D%27application%2Fvnd.google-apps.folder%27") ->
                    200 to """{"files":[{"id":"folder_1"}]}"""
                method == "GET" && url.contains("BatteryStats_Backup.json") ->
                    200 to """{"files":[{"id":"file_1"}]}"""
                method == "GET" && url.endsWith("/file_1?alt=media") ->
                    200 to backupJson
                else -> 404 to "{}"
            }
        }

        val firstRestore = SyncBackupManager.restoreFromGoogleDrive("valid_token", repo)
        assertEquals(1, firstRestore.sessionCount)
        assertEquals(1, firstRestore.telemetryCount)
        assertEquals(1, firstRestore.dischargeCount)
        assertEquals(1, firstRestore.careRecordCount)
        assertEquals(1, repo.getAllSessionsOnce().size)
        assertEquals(1, repo.getAllTelemetryOnce().size)
        assertEquals(1, repo.getAllDischargeSessionsOnce().size)
        assertEquals(1, repo.getAllDischargeSamplesOnce().size)
        assertEquals(1, repo.getAllCareRecordsOnce().size)

        // Second restore of same backup must insert 0 duplicates
        val secondRestore = SyncBackupManager.restoreFromGoogleDrive("valid_token", repo)
        assertEquals(0, secondRestore.sessionCount)
        assertEquals(0, secondRestore.telemetryCount)
        assertEquals(0, secondRestore.dischargeCount)
        assertEquals(0, secondRestore.careRecordCount)
        assertEquals(1, repo.getAllSessionsOnce().size)
    }

    @Test
    fun httpErrorCodesAndNetworkTimeoutsAreMappedClearly() = runBlocking {
        // 401 -> CloudUnauthorizedException
        CloudOAuthPkce.httpExecutor = { _, _, _, _, _ -> 401 to """{"error":{"message":"Invalid Credentials"}}""" }
        val err401 = runCatching { GoogleDriveApiClient.downloadLatestBackup("expired_tok") }.exceptionOrNull()
        assertTrue(err401 is CloudUnauthorizedException)

        // 403 insufficientPermissions -> CloudPermissionException(needsReconsent=true)
        CloudOAuthPkce.httpExecutor = { _, _, _, _, _ ->
            403 to """{"error":{"message":"Insufficient Permission","errors":[{"reason":"insufficientPermissions"}]}}"""
        }
        val err403Perm = runCatching { GoogleDriveApiClient.downloadLatestBackup("tok") }.exceptionOrNull()
        assertTrue(err403Perm is CloudPermissionException)
        assertTrue((err403Perm as CloudPermissionException).needsReconsent)

        // 403 storageQuotaExceeded -> IOException with quota message
        CloudOAuthPkce.httpExecutor = { _, _, _, _, _ ->
            403 to """{"error":{"message":"Quota exceeded","errors":[{"reason":"storageQuotaExceeded"}]}}"""
        }
        val err403Quota = runCatching { GoogleDriveApiClient.uploadBackup("tok", "{}") }.exceptionOrNull()
        assertTrue(err403Quota?.message?.contains("quota", ignoreCase = true) == true)

        // 404 on download -> missing backup message
        CloudOAuthPkce.httpExecutor = { url, _, _, _, _ ->
            when {
                url.contains("alt=media") -> 404 to "{}"
                url.contains("BatteryStats_Backup.json") -> 200 to """{"files":[{"id":"missing_id"}]}"""
                else -> 200 to """{"files":[]}"""
            }
        }
        val err404 = runCatching { GoogleDriveApiClient.downloadLatestBackup("tok") }.exceptionOrNull()
        assertTrue(err404?.message?.contains("404") == true)

        // Network timeout & offline host
        CloudOAuthPkce.httpExecutor = { _, _, _, _, _ -> throw SocketTimeoutException("timed out") }
        val errTimeout = runCatching { GoogleDriveApiClient.uploadBackup("tok", "{}") }.exceptionOrNull()
        assertTrue(errTimeout is IOException)
        assertTrue(errTimeout?.message?.contains("timeout", ignoreCase = true) == true)

        CloudOAuthPkce.httpExecutor = { _, _, _, _, _ -> throw UnknownHostException("www.googleapis.com") }
        val errHost = runCatching { GoogleDriveApiClient.downloadLatestBackup("tok") }.exceptionOrNull()
        assertTrue(errHost is IOException)
        assertTrue(errHost?.message?.contains("internet", ignoreCase = true) == true)
    }

    @Test
    fun malformedEmptyAndInvalidBackupsAreRejectedWithoutTouchingExistingData() = runBlocking {
        val repo = createFakeRepository()
        repo.insert(ChargeSession(0L, 1_700_000_000_000L, 1_700_001_000_000L, 30, 70, "2026-12-30", "AC"))

        val invalidInputs = listOf(
            "",
            "   \n ",
            "{not valid json",
            """{"foo":"bar"}""",
            """{"app":"OtherApp","sessions":[]}""",
            """{"app":"BatteryTracker","schemaVersion":2,"sessions":[],"telemetryPoints":[]}""",
            """{"app":"BatteryTracker","sessions":[{"startTime":1000,"startPercent":150,"date":"2026-12-30"}]}"""
        )

        invalidInputs.forEach { badJson ->
            val thrown = runCatching { SyncBackupManager.restoreFromJsonText(badJson, repo) }.exceptionOrNull()
            assertNotNull("Expected validation failure for: $badJson", thrown)
            assertTrue("Expected BackupValidationException, got $thrown", thrown is BackupValidationException)
        }

        // Original DB row untouched
        assertEquals(1, repo.getAllSessionsOnce().size)
        assertEquals(30, repo.getAllSessionsOnce().first().startPercent)
    }

    @Test
    fun phoneAccountErrorClassifierAndOAuthHttpExceptionClassificationWork() {
        assertEquals(TokenErrorKind.CANCELLED, PhoneAccountDiscovery.classifyErrorKind("User cancelled consent"))
        assertEquals(TokenErrorKind.UNREGISTERED_APP, PhoneAccountDiscovery.classifyErrorKind("Unregistered application SHA-1"))
        assertEquals(TokenErrorKind.UNREGISTERED_APP, PhoneAccountDiscovery.classifyErrorKind("10: DEVELOPER_ERROR"))
        assertEquals(TokenErrorKind.PLAY_SERVICES_MISSING, PhoneAccountDiscovery.classifyErrorKind("Google Play Services unavailable"))
        assertEquals(TokenErrorKind.INSUFFICIENT_PERMISSION, PhoneAccountDiscovery.classifyErrorKind("Scope denied"))
        assertEquals(TokenErrorKind.NETWORK_ERROR, PhoneAccountDiscovery.classifyErrorKind("Network timeout"))

        assertTrue(OAuthHttpException(400, "invalid_grant", "Token has been expired or revoked.").isPermanentAuthFailure)
        assertTrue(OAuthHttpException(401, "unauthorized", "Invalid credentials").isPermanentAuthFailure)
        assertFalse(OAuthHttpException(503, "temporarily_unavailable", "Try again").isPermanentAuthFailure)
    }

    private fun createFakeRepository(): ChargeRepository {
        val sessions = mutableListOf<ChargeSession>()
        var nextSessionId = 1L
        val telemetry = mutableListOf<ChargeTelemetryPoint>()
        var nextTelId = 1L
        val discharges = mutableListOf<DischargeSession>()
        var nextDischargeId = 1L
        val samples = mutableListOf<DischargeSample>()
        var nextSampleId = 1L
        val careRecords = linkedMapOf<String, DailyCareRecord>()

        val sessionDao = object : ChargeSessionDao {
            override suspend fun insert(session: ChargeSession): Long {
                val id = if (session.id > 0L) session.id else nextSessionId++
                sessions.removeAll { it.id == id }
                sessions += session.copy(id = id)
                return id
            }
            override suspend fun update(session: ChargeSession) {
                val idx = sessions.indexOfFirst { it.id == session.id }
                if (idx >= 0) sessions[idx] = session
            }
            override fun getSessionsRelevantForDay(date: String, dayStartMs: Long, dayEndMs: Long): Flow<List<ChargeSession>> = flowOf(sessions.toList())
            override fun getSessionsForDate(date: String): Flow<List<ChargeSession>> = flowOf(sessions.filter { it.date == date })
            override fun getAllSessions(): Flow<List<ChargeSession>> = flowOf(sessions.toList())
            override suspend fun getAllSessionsOnce(): List<ChargeSession> = sessions.toList()
            override fun getSessionsInRange(startDate: String, endDate: String): Flow<List<ChargeSession>> = flowOf(emptyList())
            override fun getSessionsForMonth(yearMonthPrefix: String): Flow<List<ChargeSession>> = flowOf(emptyList())
            override suspend fun getActiveSession(): ChargeSession? = sessions.lastOrNull { it.endTime == null }
            override suspend fun getAllActiveSessions(): List<ChargeSession> = sessions.filter { it.endTime == null }
            override fun getDatesWithSessions(): Flow<List<String>> = flowOf(sessions.map { it.date }.distinct())
            override fun getCountForDate(date: String): Flow<Int> = flowOf(sessions.count { it.date == date })
            override suspend fun deleteById(id: Long) { sessions.removeAll { it.id == id } }
            override suspend fun deleteAll() { sessions.clear() }
        }

        val telDao = object : ChargeTelemetryDao {
            override suspend fun insert(point: ChargeTelemetryPoint): Long {
                val id = if (point.id > 0L) point.id else nextTelId++
                telemetry += point.copy(id = id)
                return id
            }
            override fun getTelemetryForSession(sessionId: Long): Flow<List<ChargeTelemetryPoint>> = flowOf(telemetry.filter { it.sessionId == sessionId })
            override fun getTelemetryForDate(date: String): Flow<List<ChargeTelemetryPoint>> = flowOf(telemetry.filter { it.date == date })
            override suspend fun getTelemetryListForSession(sessionId: Long): List<ChargeTelemetryPoint> = telemetry.filter { it.sessionId == sessionId }
            override suspend fun getLatestPointForSession(sessionId: Long): ChargeTelemetryPoint? = telemetry.lastOrNull { it.sessionId == sessionId }
            override suspend fun deleteTelemetryForSession(sessionId: Long) { telemetry.removeAll { it.sessionId == sessionId } }
            override suspend fun getAllTelemetryOnce(): List<ChargeTelemetryPoint> = telemetry.toList()
            override suspend fun deleteAll() { telemetry.clear() }
        }

        val usageDao = object : BatteryUsageDao {
            override suspend fun insertDischarge(session: DischargeSession): Long {
                val id = if (session.id > 0L) session.id else nextDischargeId++
                discharges += session.copy(id = id)
                return id
            }
            override suspend fun updateDischarge(session: DischargeSession) {}
            override suspend fun getActiveDischargeSession(): DischargeSession? = null
            override fun observeActiveDischargeSession(): Flow<DischargeSession?> = flowOf(null)
            override fun observeRecentDischarges(limit: Int): Flow<List<DischargeSession>> = flowOf(discharges.toList())
            override suspend fun getAllDischargeSessionsOnce(): List<DischargeSession> = discharges.toList()
            override suspend fun getAllDischargeSamplesOnce(): List<DischargeSample> = samples.toList()
            override suspend fun getAllCareRecordsOnce(): List<DailyCareRecord> = careRecords.values.toList()
            override fun observeFullDischarges(limit: Int): Flow<List<DischargeSession>> = flowOf(emptyList())
            override suspend fun insertSample(sample: DischargeSample): Long {
                val id = if (sample.id > 0L) sample.id else nextSampleId++
                samples += sample.copy(id = id)
                return id
            }
            override fun observeSamplesForDischarge(sessionId: Long): Flow<List<DischargeSample>> = flowOf(samples.filter { it.dischargeSessionId == sessionId })
            override suspend fun getLatestSampleForDischarge(sessionId: Long): DischargeSample? = samples.lastOrNull { it.dischargeSessionId == sessionId }
            override suspend fun upsertCareRecord(record: DailyCareRecord) { careRecords[record.date] = record }
            override suspend fun getCareRecord(date: String): DailyCareRecord? = careRecords[date]
            override fun observeCareRecordsInRange(startDate: String, endDate: String): Flow<List<DailyCareRecord>> = flowOf(emptyList())
            override suspend fun getRecentCareRecords(limit: Int): List<DailyCareRecord> = careRecords.values.take(limit)
            override suspend fun deleteAllSamples() { samples.clear() }
            override suspend fun deleteAllDischarges() { discharges.clear() }
            override suspend fun deleteAllCareRecords() { careRecords.clear() }
        }

        return ChargeRepository(sessionDao, telDao, usageDao)
    }
}
