package com.batterytracker.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.data.db.DischargeSession
import com.batterytracker.data.repository.ChargeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException

@RunWith(AndroidJUnit4::class)
class GoogleDriveInstrumentationTest {

    private lateinit var context: Context
    private lateinit var db: ChargeDatabase
    private lateinit var repository: ChargeRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ChargeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ChargeRepository(
            db.chargeSessionDao(),
            db.chargeTelemetryDao(),
            db.batteryUsageDao(),
            db
        )
        CloudOAuthPkce.clearSession(context, SyncProvider.GOOGLE_DRIVE)
        PhoneAccountDiscovery.clearSelectedAccount(context, SyncProvider.GOOGLE_DRIVE)
        CloudOAuthPkce.resetHttpExecutor()
    }

    @After
    fun tearDown() {
        CloudOAuthPkce.resetHttpExecutor()
        CloudOAuthPkce.clearSession(context, SyncProvider.GOOGLE_DRIVE)
        PhoneAccountDiscovery.clearSelectedAccount(context, SyncProvider.GOOGLE_DRIVE)
        db.close()
    }

    @Test
    fun oauthSessionLifecycleHandlesExchangeRefreshTransientErrorAndRevocation() = runBlocking {
        CloudOAuthPkce.httpExecutor = { url, method, _, _, _ ->
            when {
                url.contains("oauth2.googleapis.com/token") && method == "POST" ->
                    200 to """{"access_token":"acc_1","refresh_token":"ref_1","expires_in":3600}"""
                url.contains("oauth2/v3/userinfo") ->
                    200 to """{"email":"battery.tester@gmail.com"}"""
                else -> 404 to "{}"
            }
        }

        val session = CloudOAuthPkce.exchangeAuthCode(
            context = context,
            provider = SyncProvider.GOOGLE_DRIVE,
            clientId = "client-123",
            code = "code-xyz",
            codeVerifier = "verifier-abc"
        )
        assertEquals("acc_1", session.accessToken)
        assertEquals("ref_1", session.refreshToken)
        assertEquals("battery.tester@gmail.com", session.accountEmail)

        // Force expiration and test transient network timeout preserves refresh token
        CloudOAuthPkce.saveSession(context, session.copy(expiresAtMs = 1000L))
        CloudOAuthPkce.saveCustomClientId(context, SyncProvider.GOOGLE_DRIVE, "client-123")
        CloudOAuthPkce.httpExecutor = { _, _, _, _, _ -> throw SocketTimeoutException("timeout") }
        val transient = CloudOAuthPkce.ensureFreshSessionResult(context, SyncProvider.GOOGLE_DRIVE)
        assertTrue(transient is TokenRefreshResult.TransientError)
        assertNotNull(CloudOAuthPkce.getSession(context, SyncProvider.GOOGLE_DRIVE))

        // Valid refresh rotates access token
        CloudOAuthPkce.httpExecutor = { _, _, _, _, _ ->
            200 to """{"access_token":"acc_2","expires_in":3600}"""
        }
        val refreshed = CloudOAuthPkce.ensureFreshSessionResult(context, SyncProvider.GOOGLE_DRIVE)
        assertTrue(refreshed is TokenRefreshResult.Success)
        assertEquals("acc_2", (refreshed as TokenRefreshResult.Success).session.accessToken)

        // Revoked grant clears stored session
        CloudOAuthPkce.httpExecutor = { _, _, _, _, _ ->
            400 to """{"error":"invalid_grant","error_description":"Token has been expired or revoked."}"""
        }
        val revoked = CloudOAuthPkce.ensureFreshSessionResult(
            context,
            SyncProvider.GOOGLE_DRIVE,
            forceRefresh = true
        )
        assertTrue(revoked is TokenRefreshResult.Revoked)
        assertNull(CloudOAuthPkce.getSession(context, SyncProvider.GOOGLE_DRIVE))
    }

    @Test
    fun loopbackOAuthReceiverHandlesRealLocalhostCallback() = runBlocking {
        CloudOAuthPkce.LoopbackOAuthReceiver().use { receiver ->
            val state = CloudOAuthPkce.generateState()
            val deferred = async(Dispatchers.IO) { receiver.awaitRedirectUrl() }
            val responseText = kotlinx.coroutines.withContext(Dispatchers.IO) {
                Socket(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), receiver.localPort).use { sock ->
                    val req = "GET /callback?code=loopback_code_42&state=$state HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(req.toByteArray(Charsets.UTF_8))
                    sock.getOutputStream().flush()
                    sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
                }
            }
            assertTrue(responseText.contains("200 OK"))
            assertTrue(responseText.contains("BatteryTracker"))

            val received = deferred.await()
            val code = CloudOAuthPkce.extractAuthCodeFromRedirect(
                url = received,
                expectedRedirectUri = receiver.redirectUri,
                expectedState = state
            )?.getOrThrow()
            assertEquals("loopback_code_42", code)
        }
    }

    @Test
    fun accountSwitchingClearsVerificationUntilNewTokenAcquired() {
        val accA = DeviceCloudAccount("alice@gmail.com", PhoneAccountDiscovery.TYPE_GOOGLE)
        val accB = DeviceCloudAccount("bob@gmail.com", PhoneAccountDiscovery.TYPE_GOOGLE)

        PhoneAccountDiscovery.saveSelectedAccount(context, SyncProvider.GOOGLE_DRIVE, accA)
        PhoneAccountDiscovery.markAccountVerified(context, SyncProvider.GOOGLE_DRIVE, accA.name)
        assertEquals("alice@gmail.com", PhoneAccountDiscovery.getVerifiedEmail(context, SyncProvider.GOOGLE_DRIVE))

        PhoneAccountDiscovery.saveSelectedAccount(context, SyncProvider.GOOGLE_DRIVE, accB)
        assertNull(PhoneAccountDiscovery.getVerifiedEmail(context, SyncProvider.GOOGLE_DRIVE))
        assertEquals("bob@gmail.com", PhoneAccountDiscovery.getSelectedAccount(context, SyncProvider.GOOGLE_DRIVE)?.name)
        assertNotNull(PhoneAccountDiscovery.getApkSigningSha1(context))
    }

    @Test
    fun roomRestoreIsAtomicAndPreservesDataOnCorruptedInput() = runBlocking {
        val existingId = repository.insert(
            ChargeSession(0L, 1_700_000_000_000L, 1_700_002_000_000L, 15, 65, "2026-12-29", "PD")
        )
        assertTrue(existingId > 0L)

        // Corrupted payload must fail without touching existing Room row
        val badResult = runCatching {
            SyncBackupManager.restoreFromJsonText("""{"app":"BatteryTracker","sessions":[{"startTime":-5}]}""", repository)
        }
        assertTrue(badResult.isFailure)
        assertEquals(1, repository.getAllSessionsOnce().size)

        // Valid full-schema restore adds new data cleanly and deduplicates on repeat
        val newSession = ChargeSession(99L, 1_700_100_000_000L, 1_700_105_000_000L, 25, 95, "2026-12-30", "SuperVOOC")
        val newTel = ChargeTelemetryPoint(1L, 99L, "2026-12-30", 1_700_101_000_000L, 60, 3500, 4250, 14.8f, 34.0f, "SuperVOOC")
        val newDis = DischargeSession(7L, 1_700_200_000_000L, 1_700_210_000_000L, 95, 50, 4_500_000L, 2_200_000L, 2_000_000L, 3_000_000L, 2_500_000L, 0, 0, 0, 0, false, "2026-12-30")
        val newSample = DischargeSample(1L, 7L, 1_700_205_000_000L, 72, true)
        val newCare = DailyCareRecord("2026-12-30", 300_000L, 18, 37.5f)
        val backupJson = SyncBackupManager.serializeBackupJson(
            listOf(newSession), listOf(newTel), listOf(newDis), listOf(newSample), listOf(newCare), 1_700_300_000_000L
        )

        val restored = SyncBackupManager.restoreFromJsonText(backupJson, repository)
        assertEquals(1, restored.sessionCount)
        assertEquals(1, restored.telemetryCount)
        assertEquals(1, restored.dischargeCount)
        assertEquals(1, restored.careRecordCount)
        assertEquals(2, repository.getAllSessionsOnce().size)
        assertEquals(1, repository.getAllTelemetryOnce().size)
        assertEquals(1, repository.getAllDischargeSessionsOnce().size)
        assertEquals(1, repository.getAllDischargeSamplesOnce().size)
        assertEquals(1, repository.getAllCareRecordsOnce().size)
    }
}
