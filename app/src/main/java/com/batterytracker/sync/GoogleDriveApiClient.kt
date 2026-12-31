package com.batterytracker.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException

data class CloudFileUploadResult(
    val fileId: String,
    val remotePath: String,
    val accountEmail: String? = null
)

/**
 * Exception indicating an expired or revoked OAuth token so callers can refresh/re-consent.
 */
class CloudUnauthorizedException(message: String) : IOException(message)

/**
 * Exception indicating insufficient Drive permissions / missing drive.file scope or disabled API.
 */
class CloudPermissionException(
    message: String,
    val needsReconsent: Boolean = false
) : IOException(message)

/**
 * Direct Google Drive REST API v3 client.
 * Uploads and downloads BatteryTracker backups directly to "BatteryTracker/BatteryStats_Backup.json"
 * in the user's Google Drive without opening Android's file manager.
 */
object GoogleDriveApiClient {

    private const val FOLDER_NAME = "BatteryTracker"
    const val DEFAULT_FILE_NAME = "BatteryStats_Backup.json"
    private const val FILES_ENDPOINT = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD_ENDPOINT = "https://www.googleapis.com/upload/drive/v3/files"
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"

    suspend fun uploadBackup(
        accessToken: String,
        jsonText: String,
        fileName: String = DEFAULT_FILE_NAME,
        onProgress: (String) -> Unit = {}
    ): CloudFileUploadResult = withContext(Dispatchers.IO) {
        if (accessToken.isBlank()) {
            throw CloudUnauthorizedException("Missing Google Drive access token. Please sign in again.")
        }
        onProgress("Checking Google Drive folder...")
        val folderId = findOrCreateFolder(accessToken, FOLDER_NAME)

        onProgress("Checking existing backup in Drive...")
        val existingFileId = findFileInFolder(accessToken, folderId, fileName)

        val fileId = if (existingFileId != null) {
            onProgress("Updating existing $fileName...")
            updateExistingFile(accessToken, existingFileId, jsonText)
        } else {
            onProgress("Uploading new $fileName...")
            createFileMultipart(accessToken, folderId, fileName, jsonText)
        }
        if (fileId.isBlank()) {
            throw IOException("Google Drive did not return a file ID for $fileName.")
        }
        CloudFileUploadResult(
            fileId = fileId,
            remotePath = "My Drive/$FOLDER_NAME/$fileName"
        )
    }

    suspend fun downloadLatestBackup(
        accessToken: String,
        fileName: String = DEFAULT_FILE_NAME,
        onProgress: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        if (accessToken.isBlank()) {
            throw CloudUnauthorizedException("Missing Google Drive access token. Please sign in again.")
        }
        onProgress("Locating $FOLDER_NAME folder in Google Drive...")
        val folderQuery = "name='${escapeQuery(FOLDER_NAME)}' and mimeType='$FOLDER_MIME' and trashed=false"
        val folderId = queryFirstFileId(accessToken, folderQuery)

        onProgress("Finding latest $fileName backup...")
        val fileId = if (folderId != null) {
            findFileInFolder(accessToken, folderId, fileName)
        } else {
            null
        } ?: queryFirstFileId(accessToken, "name='${escapeQuery(fileName)}' and trashed=false")
            ?: throw IOException("No $fileName backup found in your Google Drive yet.")

        onProgress("Downloading $fileName...")
        val url = "$FILES_ENDPOINT/$fileId?alt=media"
        val (code, body) = executeDriveRequest(
            urlStr = url,
            method = "GET",
            accessToken = accessToken,
            action = "download Google Drive backup"
        )
        checkHttpStatus(code, body, "download Google Drive backup")
        if (body.isBlank()) {
            throw IOException("Downloaded Google Drive backup file ($fileName) is empty.")
        }
        body
    }

    private fun findOrCreateFolder(accessToken: String, folderName: String): String {
        val q = "name='${escapeQuery(folderName)}' and mimeType='$FOLDER_MIME' and trashed=false"
        queryFirstFileId(accessToken, q)?.let { return it }

        val meta = JSONObject().apply {
            put("name", folderName)
            put("mimeType", FOLDER_MIME)
        }.toString()
        val (code, body) = executeDriveRequest(
            urlStr = "$FILES_ENDPOINT?fields=id",
            method = "POST",
            accessToken = accessToken,
            contentType = "application/json; charset=UTF-8",
            bodyBytes = meta.toByteArray(Charsets.UTF_8),
            action = "create Drive folder"
        )
        checkHttpStatus(code, body, "create Drive folder")
        return parseRequiredId(body, "create Drive folder")
    }

    private fun findFileInFolder(accessToken: String, folderId: String, fileName: String): String? {
        val q = "name='${escapeQuery(fileName)}' and '${escapeQuery(folderId)}' in parents and trashed=false"
        return queryFirstFileId(accessToken, q)
    }

    private fun queryFirstFileId(accessToken: String, query: String): String? {
        val encodedQ = URLEncoder.encode(query, "UTF-8")
        val url = "$FILES_ENDPOINT?q=$encodedQ&spaces=drive&fields=files(id,name,modifiedTime)&orderBy=modifiedTime%20desc"
        val (code, body) = executeDriveRequest(
            urlStr = url,
            method = "GET",
            accessToken = accessToken,
            action = "search Google Drive"
        )
        checkHttpStatus(code, body, "search Google Drive")
        return parseFirstFileId(body)
    }

    private fun updateExistingFile(accessToken: String, fileId: String, jsonText: String): String {
        val url = "$UPLOAD_ENDPOINT/$fileId?uploadType=media&fields=id"
        val (code, body) = executeDriveRequest(
            urlStr = url,
            method = "PATCH",
            accessToken = accessToken,
            contentType = "application/json; charset=UTF-8",
            bodyBytes = jsonText.toByteArray(Charsets.UTF_8),
            action = "update Google Drive backup"
        )
        checkHttpStatus(code, body, "update Google Drive backup")
        val updatedId = runCatching { JSONObject(body).optString("id") }.getOrNull().orEmpty()
        return updatedId.ifBlank { fileId }
    }

    private fun createFileMultipart(
        accessToken: String,
        folderId: String,
        fileName: String,
        jsonText: String
    ): String {
        val boundary = "BatteryTrackerBoundary_${System.currentTimeMillis()}"
        val metadata = JSONObject().apply {
            put("name", fileName)
            put("parents", JSONArray().put(folderId))
            put("mimeType", "application/json")
        }.toString()
        val multipartBody = buildMultipartBody(boundary, metadata, jsonText)
        val (code, body) = executeDriveRequest(
            urlStr = "$UPLOAD_ENDPOINT?uploadType=multipart&fields=id",
            method = "POST",
            accessToken = accessToken,
            contentType = "multipart/related; boundary=$boundary",
            bodyBytes = multipartBody,
            action = "upload Google Drive backup"
        )
        checkHttpStatus(code, body, "upload Google Drive backup")
        return parseRequiredId(body, "upload Google Drive backup")
    }

    private fun executeDriveRequest(
        urlStr: String,
        method: String,
        accessToken: String,
        contentType: String? = null,
        bodyBytes: ByteArray? = null,
        action: String
    ): Pair<Int, String> {
        return try {
            CloudOAuthPkce.httpExecutor(urlStr, method, accessToken, contentType, bodyBytes)
        } catch (e: SocketTimeoutException) {
            throw IOException("Network timeout while trying to $action. Check your connection and retry.", e)
        } catch (e: UnknownHostException) {
            throw IOException("No internet connection while trying to $action.", e)
        } catch (e: IOException) {
            if (e is CloudUnauthorizedException || e is CloudPermissionException) throw e
            throw IOException("Network error while trying to $action: ${e.localizedMessage ?: "connection failed"}", e)
        }
    }

    private fun parseRequiredId(body: String, action: String): String {
        val id = runCatching { JSONObject(body).optString("id") }.getOrNull().orEmpty()
        if (id.isBlank()) {
            throw IOException("Unexpected empty response while trying to $action.")
        }
        return id
    }

    internal fun parseFirstFileId(jsonBody: String): String? {
        val files = runCatching { JSONObject(jsonBody).optJSONArray("files") }.getOrNull() ?: return null
        if (files.length() == 0) return null
        return files.getJSONObject(0).optString("id").takeIf { it.isNotBlank() }
    }

    internal fun buildMultipartBody(boundary: String, metadataJson: String, fileContent: String): ByteArray {
        val payload = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadataJson).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(fileContent).append("\r\n")
            append("--").append(boundary).append("--\r\n")
        }
        return payload.toByteArray(Charsets.UTF_8)
    }

    internal fun checkHttpStatus(code: Int, body: String, action: String) {
        if (code in 200..299) return
        if (code == 401) {
            throw CloudUnauthorizedException("Google authorization expired or was revoked while trying to $action.")
        }

        val errObj = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
        val detail = errObj?.optString("message")?.takeIf { it.isNotBlank() }
        val reasons = buildList {
            val arr = errObj?.optJSONArray("errors")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i)?.optString("reason")?.trim()
                    if (!r.isNullOrBlank()) add(r.lowercase())
                }
            }
            val topStatus = errObj?.optString("status")?.trim()
            if (!topStatus.isNullOrBlank()) add(topStatus.lowercase())
        }

        if (code == 403) {
            val isScopeOrPerm = reasons.any {
                it.contains("insufficient") ||
                    it.contains("permission") ||
                    it.contains("forbidden") ||
                    it.contains("access_denied")
            } || (detail?.contains("insufficient", ignoreCase = true) == true)
            if (isScopeOrPerm) {
                throw CloudPermissionException(
                    "Google Drive permission was denied or revoked (drive.file access required). Please reconnect and grant Drive access.",
                    needsReconsent = true
                )
            }
            val isQuota = reasons.any { it.contains("quota") || it.contains("storage") }
            if (isQuota) {
                throw IOException("Google Drive storage quota exceeded. Free up space in Google Drive and retry.")
            }
            val isApiDisabled = reasons.any { it.contains("accessnotconfigured") } ||
                (detail?.contains("has not been used in project", ignoreCase = true) == true)
            if (isApiDisabled) {
                throw CloudPermissionException(
                    "Google Drive API is not enabled in the Google Cloud project.",
                    needsReconsent = false
                )
            }
            throw CloudPermissionException(detail ?: "Google Drive access forbidden (HTTP 403) during $action.", needsReconsent = true)
        }

        if (code == 404) {
            throw IOException("Requested Google Drive backup file or folder was not found (HTTP 404).")
        }

        throw IOException(detail ?: "Google Drive HTTP $code during $action")
    }

    private fun escapeQuery(value: String): String = value.replace("\\", "\\\\").replace("'", "\\'")
}
