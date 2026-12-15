package com.batterytracker.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun isNewerVersion_handlesSemanticVersions() {
        assertTrue(AppUpdateManager.isNewerVersion("v1.1", "1.0"))
        assertTrue(AppUpdateManager.isNewerVersion("1.0.1", "1.0"))
        assertTrue(AppUpdateManager.isNewerVersion("v2.0", "1.9.9"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.0", "1.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.0.0", "1.0"))
        assertFalse(AppUpdateManager.isNewerVersion("0.9", "1.0"))
    }

    @Test
    fun parseReleaseJson_extractsApkAsset() {
        val sampleJson = """
            {
              "tag_name": "v1.1",
              "body": "Bug fixes and improvements",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://example.com/checksums.txt"
                },
                {
                  "name": "BatteryTracker-v1.1.apk",
                  "size": 7511228,
                  "browser_download_url": "https://github.com/vinaykrofficial/Battery-Stats/releases/download/v1.1/BatteryTracker-v1.1.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateManager.parseReleaseJson(sampleJson)
        assertNotNull(release)
        assertEquals("v1.1", release!!.tagName)
        assertEquals("1.1", release.versionName)
        assertEquals("BatteryTracker-v1.1.apk", release.apkName)
        assertEquals(7511228L, release.apkSizeBytes)
        assertTrue(release.apkUrl.endsWith(".apk"))
    }
}
