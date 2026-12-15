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

    @Test
    fun webFallbackParsers_extractTagApkAndAtomNotes() {
        assertEquals(
            "v1.2.6",
            AppUpdateManager.parseTagFromLocation("https://github.com/vinaykrofficial/Battery-Stats/releases/tag/v1.2.6")
        )

        val html = """<a href="/vinaykrofficial/Battery-Stats/releases/download/v1.2.6/BatteryTracker-v1.2.6.apk" rel="nofollow">"""
        val apkPair = AppUpdateManager.parseApkUrlFromExpandedAssets(html, "v1.2.6")
        assertNotNull(apkPair)
        assertEquals(
            "https://github.com/vinaykrofficial/Battery-Stats/releases/download/v1.2.6/BatteryTracker-v1.2.6.apk",
            apkPair!!.first
        )
        assertEquals("BatteryTracker-v1.2.6.apk", apkPair.second)

        val atom = """
            <feed>
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/vinaykrofficial/Battery-Stats/releases/tag/v1.2.6"/>
                <content type="html">&lt;h3&gt;What&#39;s New&lt;/h3&gt;&lt;ul&gt;&lt;li&gt;Fixed &lt;strong&gt;HTTP 403&lt;/strong&gt; update check.&lt;/li&gt;&lt;/ul&gt;</content>
              </entry>
            </feed>
        """.trimIndent()
        val notes = AppUpdateManager.parseReleaseNotesFromAtom(atom, "v1.2.6")
        assertTrue(notes.contains("### What's New"))
        assertTrue(notes.contains("- Fixed **HTTP 403** update check."))
    }
}
