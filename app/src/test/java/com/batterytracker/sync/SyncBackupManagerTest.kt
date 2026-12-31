package com.batterytracker.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncBackupManagerTest {

    @Test
    fun serializeAndParseRoundTripPreservesSessionsAndTelemetry() {
        val sessions = listOf(
            com.batterytracker.data.db.ChargeSession(
                id = 12L,
                startTime = 1_700_000_000_000L,
                endTime = 1_700_003_600_000L,
                startPercent = 24,
                endPercent = 88,
                date = "2026-12-16",
                chargeType = "AC"
            )
        )
        val telemetry = listOf(
            com.batterytracker.data.db.ChargeTelemetryPoint(
                id = 5L,
                sessionId = 12L,
                date = "2026-12-16",
                timestamp = 1_700_001_000_000L,
                batteryPercent = 45,
                currentMa = 2850,
                voltageMv = 4210,
                powerWatts = 12.0f,
                temperatureC = 34.5f,
                detectedProtocol = "USB PD"
            )
        )

        val json = SyncBackupManager.serializeBackupJson(sessions, telemetry, 1_700_004_000_000L)
        val parsed = SyncBackupManager.parseBackupJson(json)

        assertEquals(1_700_004_000_000L, parsed.exportedAt)
        assertEquals(1, parsed.sessions.size)
        assertEquals(12L, parsed.sessions[0].id)
        assertEquals(24, parsed.sessions[0].startPercent)
        assertEquals(88, parsed.sessions[0].endPercent)
        assertEquals(1, parsed.telemetryPoints.size)
        assertEquals(2850, parsed.telemetryPoints[0].currentMa)
        assertEquals("USB PD", parsed.telemetryPoints[0].detectedProtocol)
    }

    @Test
    fun pkceChallengeAndRedirectParsingWorkCorrectly() {
        val verifier = CloudOAuthPkce.generateCodeVerifier()
        val challenge = CloudOAuthPkce.generateCodeChallenge(verifier)
        assertTrue(verifier.length >= 43)
        assertNotEquals(verifier, challenge)

        val authUrl = CloudOAuthPkce.buildAuthorizeUrl(
            provider = SyncProvider.ONEDRIVE,
            clientId = "test-client-id",
            codeChallenge = challenge,
            loginHint = "vinay@outlook.com"
        )
        assertTrue(authUrl.contains("login.microsoftonline.com"))
        assertTrue(authUrl.contains("client_id=test-client-id"))
        assertTrue(authUrl.contains("login_hint=vinay%40outlook.com"))

        assertNull(CloudOAuthPkce.extractAuthCodeFromRedirect("https://example.com/other"))
        val ok = CloudOAuthPkce.extractAuthCodeFromRedirect(
            "${CloudOAuthPkce.REDIRECT_URI}?code=abc123&state=xyz"
        )
        assertEquals("abc123", ok?.getOrNull())

        val err = CloudOAuthPkce.extractAuthCodeFromRedirect(
            "${CloudOAuthPkce.REDIRECT_URI}?error=access_denied&error_description=User%20cancelled"
        )
        assertTrue(err?.isFailure == true)
        assertEquals("User cancelled", err?.exceptionOrNull()?.message)
    }

    @Test
    fun driveAndOneDriveJsonParsersHandleValidAndErrorResponses() {
        val driveListJson = """{"files":[{"id":"file_999","name":"BatteryStats_Backup.json"}]}"""
        assertEquals("file_999", GoogleDriveApiClient.parseFirstFileId(driveListJson))
        assertNull(GoogleDriveApiClient.parseFirstFileId("""{"files":[]}"""))

        val multipart = String(
            GoogleDriveApiClient.buildMultipartBody("BOUND", """{"name":"b.json"}""", """{"a":1}"""),
            Charsets.UTF_8
        )
        assertTrue(multipart.contains("--BOUND"))
        assertTrue(multipart.contains("""{"a":1}"""))

        val graphErr = """{"error":{"code":"InvalidAuthenticationToken","message":"CompactToken parsing failed"}}"""
        assertEquals("CompactToken parsing failed", OneDriveApiClient.extractGraphError(graphErr))
    }

    @Test
    fun extendedBackupRoundTripPreservesDischargeSamplesAndCareRecords() {
        val discharge = com.batterytracker.data.db.DischargeSession(
            id = 7L,
            startTime = 1_700_000_000_000L,
            endTime = 1_700_010_000_000L,
            startPercent = 96,
            endPercent = 42,
            startChargeUah = 4_800_000L,
            endChargeUah = 2_100_000L,
            screenOnMs = 3_600_000L,
            screenOffMs = 5_400_000L,
            deepSleepMs = 1_200_000L,
            wifiScreenOnMs = 900_000L,
            wifiScreenOffMs = 1_500_000L,
            mobileScreenOnMs = 600_000L,
            mobileScreenOffMs = 1_000_000L,
            fromFull = true,
            date = "2026-12-16"
        )
        val sample = com.batterytracker.data.db.DischargeSample(
            id = 3L,
            dischargeSessionId = 7L,
            timestamp = 1_700_001_000_000L,
            batteryPercent = 90,
            isScreenOn = true
        )
        val care = com.batterytracker.data.db.DailyCareRecord(
            date = "2026-12-16",
            timeAt100Ms = 600_000L,
            minPercentSeen = 18,
            maxTempC = 39.5f
        )

        val json = SyncBackupManager.serializeBackupJson(
            emptyList(),
            emptyList(),
            listOf(discharge),
            listOf(sample),
            listOf(care),
            1_700_020_000_000L
        )
        val parsed = SyncBackupManager.parseBackupJson(json)

        assertEquals(2, org.json.JSONObject(json).getInt("schemaVersion"))
        assertEquals(1, parsed.dischargeSessions.size)
        assertEquals(discharge.startChargeUah, parsed.dischargeSessions[0].startChargeUah)
        assertEquals(discharge.deepSleepMs, parsed.dischargeSessions[0].deepSleepMs)
        assertEquals(1, parsed.dischargeSamples.size)
        assertEquals(90, parsed.dischargeSamples[0].batteryPercent)
        assertEquals(1, parsed.careRecords.size)
        assertEquals(600_000L, parsed.careRecords[0].timeAt100Ms)
        assertEquals(39.5f, parsed.careRecords[0].maxTempC, 0.001f)
    }
}
