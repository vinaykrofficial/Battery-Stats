package com.batterytracker.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Direct Microsoft Graph OneDrive REST API v1.0 client.
 * Saves and restores backups under "BatteryTracker/BatteryStats_Backup.json" directly in OneDrive
 * without launching Android's file manager.
 */
object OneDriveApiClient {

    private const val GRAPH_BASE = "https://graph.microsoft.com/v1.0"
    const val DEFAULT_FILE_NAME = "BatteryStats_Backup.json"

    suspend fun fetchUserEmail(accessToken: String): String = withContext(Dispatchers.IO) {
        val (code, body) = CloudOAuthPkce.executeHttpJson(
            urlStr = "$GRAPH_BASE/me?\$select=mail,userPrincipalName",
            method = "GET",
            bearerToken = accessToken
        )
        if (code == 401) throw CloudUnauthorizedException("Microsoft OneDrive session expired.")
        if (code !in 200..299) return@withContext ""
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext ""
        json.optString("mail").takeIf { it.isNotBlank() }
            ?: json.optString("userPrincipalName").orEmpty()
    }

    suspend fun uploadBackup(
        accessToken: String,
        jsonText: String,
        fileName: String = DEFAULT_FILE_NAME
    ): CloudFileUploadResult = withContext(Dispatchers.IO) {
        val remotePath = "BatteryTracker/$fileName"
        val url = "$GRAPH_BASE/me/drive/root:/$remotePath:/content"
        val (code, body) = CloudOAuthPkce.executeHttpJson(
            urlStr = url,
            method = "PUT",
            bearerToken = accessToken,
            contentType = "application/json; charset=UTF-8",
            bodyBytes = jsonText.toByteArray(Charsets.UTF_8)
        )
        if (code == 401) throw CloudUnauthorizedException("Microsoft OneDrive session expired.")
        if (code !in 200..299) {
            throw IOException(extractGraphError(body) ?: "OneDrive upload failed (HTTP $code)")
        }
        val id = runCatching { JSONObject(body).optString("id") }.getOrNull().orEmpty()
        CloudFileUploadResult(fileId = id, remotePath = "OneDrive/$remotePath")
    }

    suspend fun downloadLatestBackup(
        accessToken: String,
        fileName: String = DEFAULT_FILE_NAME
    ): String = withContext(Dispatchers.IO) {
        val remotePath = "BatteryTracker/$fileName"
        val url = "$GRAPH_BASE/me/drive/root:/$remotePath:/content"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            val code = conn.responseCode
            if (code == 401) throw CloudUnauthorizedException("Microsoft OneDrive session expired.")
            if (code == 404) throw IOException("No $fileName backup found in your OneDrive yet.")
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                    ?: throw IOException("OneDrive download redirect missing Location header.")
                // Follow pre-authenticated Azure blob URL without forwarding Graph bearer token
                val (blobCode, blobBody) = CloudOAuthPkce.executeHttpJson(urlStr = location, method = "GET")
                if (blobCode !in 200..299) {
                    throw IOException("OneDrive blob download failed (HTTP $blobCode)")
                }
                return@withContext blobBody
            }
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException(extractGraphError(body) ?: "OneDrive download failed (HTTP $code)")
            }
            body
        } finally {
            conn.disconnect()
        }
    }

    internal fun extractGraphError(body: String): String? {
        return runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}
