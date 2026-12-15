package com.batterytracker.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSizeBytes: Long
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String, val latestTag: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

object AppUpdateManager {

    private const val REPO_PATH = "vinaykrofficial/Battery-Stats"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/$REPO_PATH/releases/latest"
    private const val LATEST_RELEASE_WEB =
        "https://github.com/$REPO_PATH/releases/latest"
    private const val RELEASES_ATOM =
        "https://github.com/$REPO_PATH/releases.atom"

    fun normalizeVersion(version: String): String =
        version.trim().removePrefix("v").removePrefix("V").substringBefore("-")

    fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
        val remoteParts = normalizeVersion(remoteVersion).split(".").map { it.toIntOrNull() ?: 0 }
        val currentParts = normalizeVersion(currentVersion).split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    internal fun parseReleaseJson(jsonText: String): ReleaseInfo? {
        val json = JSONObject(jsonText)
        val tagName = json.optString("tag_name", "").trim()
        if (tagName.isEmpty()) return null
        val versionName = normalizeVersion(tagName)
        val body = json.optString("body", "").trim()
        val assets = json.optJSONArray("assets") ?: return null

        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            val size = asset.optLong("size", 0L)
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotEmpty()) {
                return ReleaseInfo(
                    tagName = tagName,
                    versionName = versionName,
                    releaseNotes = body,
                    apkUrl = url,
                    apkName = name,
                    apkSizeBytes = size
                )
            }
        }
        return null
    }

    internal fun parseTagFromLocation(location: String?): String? {
        if (location.isNullOrBlank()) return null
        val marker = "/releases/tag/"
        val idx = location.indexOf(marker)
        if (idx < 0) return null
        return location.substring(idx + marker.length)
            .substringBefore("?")
            .substringBefore("#")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    internal fun parseApkUrlFromExpandedAssets(html: String, tagName: String): Pair<String, String>? {
        val regex = Regex("""href="(/$REPO_PATH/releases/download/[^"]+\.apk)"""")
        val match = regex.find(html) ?: return null
        val path = match.groupValues[1]
        val apkName = path.substringAfterLast("/").ifBlank { "BatteryTracker-$tagName.apk" }
        return "https://github.com$path" to apkName
    }

    internal fun parseReleaseNotesFromAtom(atomXml: String, tagName: String): String {
        val tagMarker = "/releases/tag/$tagName"
        val entryRegex = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
        val entryMatch = entryRegex.findAll(atomXml).firstOrNull {
            it.value.contains(tagMarker)
        } ?: return ""

        val contentRegex = Regex("<content[^>]*>(.*?)</content>", RegexOption.DOT_MATCHES_ALL)
        val rawHtmlEncoded = contentRegex.find(entryMatch.value)?.groupValues?.get(1) ?: return ""
        val html = decodeXmlEntities(rawHtmlEncoded)

        return html
            .replace(Regex("<h[1-6][^>]*>(.*?)</h[1-6]>", RegexOption.DOT_MATCHES_ALL)) {
                "\n### ${stripHtmlTags(it.groupValues[1]).trim()}\n"
            }
            .replace(Regex("<li[^>]*>(.*?)</li>", RegexOption.DOT_MATCHES_ALL)) {
                "- ${stripHtmlTags(convertInlineTags(it.groupValues[1])).trim()}\n"
            }
            .replace(Regex("<p[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)) {
                "${stripHtmlTags(convertInlineTags(it.groupValues[1])).trim()}\n"
            }
            .let { stripHtmlTags(it) }
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun convertInlineTags(fragment: String): String {
        return fragment
            .replace(Regex("<strong[^>]*>(.*?)</strong>", RegexOption.DOT_MATCHES_ALL), "**$1**")
            .replace(Regex("<b[^>]*>(.*?)</b>", RegexOption.DOT_MATCHES_ALL), "**$1**")
            .replace(Regex("<code[^>]*>(.*?)</code>", RegexOption.DOT_MATCHES_ALL), "`$1`")
    }

    private fun stripHtmlTags(text: String): String =
        text.replace(Regex("<[^>]+>"), "")

    private fun decodeXmlEntities(text: String): String {
        return text
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        // 1. Try GitHub REST API first when not rate-limited
        try {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "BatteryTracker-Android/$currentVersion")
            }
            try {
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val release = parseReleaseJson(body)
                    if (release != null) {
                        return@withContext evaluateRelease(release, currentVersion)
                    }
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            // Fall through to rate-limit-free GitHub web endpoints
        }

        // 2. Fallback: GitHub public web endpoints (exempt from 60 req/hr API 403 rate limit)
        checkViaGitHubWeb(currentVersion)
    }

    internal fun checkViaGitHubWeb(currentVersion: String): UpdateCheckResult {
        return try {
            val latestConn = (URL(LATEST_RELEASE_WEB).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", "Mozilla/5.0 BatteryTracker-Android/$currentVersion")
            }
            val tagName = try {
                val code = latestConn.responseCode
                val location = latestConn.getHeaderField("Location")
                if (code in listOf(301, 302, 303, 307, 308)) {
                    parseTagFromLocation(location)
                } else {
                    null
                }
            } finally {
                latestConn.disconnect()
            } ?: return UpdateCheckResult.Error("Unable to resolve latest release")

            val versionName = normalizeVersion(tagName)

            val expandedHtml = fetchText("https://github.com/$REPO_PATH/releases/expanded_assets/$tagName")
            val (apkUrl, apkName) = parseApkUrlFromExpandedAssets(expandedHtml.orEmpty(), tagName)
                ?: ("https://github.com/$REPO_PATH/releases/download/$tagName/BatteryTracker-$tagName.apk" to "BatteryTracker-$tagName.apk")

            val atomXml = fetchText(RELEASES_ATOM).orEmpty()
            val notes = parseReleaseNotesFromAtom(atomXml, tagName)

            val release = ReleaseInfo(
                tagName = tagName,
                versionName = versionName,
                releaseNotes = notes,
                apkUrl = apkUrl,
                apkName = apkName,
                apkSizeBytes = 0L
            )
            evaluateRelease(release, currentVersion)
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.localizedMessage ?: "Unable to check for updates")
        }
    }

    private fun evaluateRelease(release: ReleaseInfo, currentVersion: String): UpdateCheckResult {
        return if (isNewerVersion(release.versionName, currentVersion)) {
            UpdateCheckResult.UpdateAvailable(release)
        } else {
            UpdateCheckResult.UpToDate(currentVersion, release.tagName)
        }
    }

    private fun fetchText(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", "Mozilla/5.0 BatteryTracker-Android")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles()?.forEach { it.delete() }

        val targetName = release.apkName.ifBlank { "BatteryTracker-update.apk" }
        val tempFile = File(updatesDir, "$targetName.tmp")
        val finalFile = File(updatesDir, targetName)

        val conn = openConnectionFollowingRedirects(release.apkUrl)
        try {
            val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L
            var lastEmitTime = 0L

            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitTime >= 100L) {
                            lastEmitTime = now
                            val pct = if (totalBytes > 0L) {
                                ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else 0
                            withContext(Dispatchers.Main) {
                                onProgress(downloaded, totalBytes, pct)
                            }
                        }
                    }
                    output.flush()
                }
            }

            withContext(Dispatchers.Main) {
                onProgress(downloaded, maxOf(totalBytes, downloaded), 100)
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            finalFile
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnectionFollowingRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "BatteryTracker-Android")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect without Location header (HTTP $code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw IllegalStateException("Download failed with HTTP $code")
            }
        }
        throw IllegalStateException("Too many redirects while downloading update")
    }

    fun buildInstallIntent(context: Context, apkFile: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
    }

    fun formatBytesMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.getDefault(), "%.1f MB", mb)
    }
}
