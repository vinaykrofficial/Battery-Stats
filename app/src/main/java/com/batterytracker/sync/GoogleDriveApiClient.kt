package com.batterytracker.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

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
        fileName: String = DEFAULT_FILE_NAME
    ): CloudFileUploadResult = withContext(Dispatchers.IO) {
        val folderId = findOrCreateFolder(accessToken, FOLDER_NAME)
        val existingFileId = findFileInFolder(accessToken, folderId, fileName)

        val fileId = if (existingFileId != null) {
            updateExistingFile(accessToken, existingFileId, jsonText)
        } else {
            createFileMultipart(accessToken, folderId, fileName, jsonText)
        }
        CloudFileUploadResult(
            fileId = fileId,
            remotePath = "My Drive/$FOLDER_NAME/$fileName"
        )
    }

    suspend fun downloadLatestBackup(
        accessToken: String,
        fileName: String = DEFAULT_FILE_NAME
    ): String = withContext(Dispatchers.IO) {
        val folderQuery = "name='${escapeQuery(FOLDER_NAME)}' and mimeType='$FOLDER_MIME' and trashed=false"
        val folderId = queryFirstFileId(accessToken, folderQuery)
        val fileId = if (folderId != null) {
            findFileInFolder(accessToken, folderId, fileName)
        } else {
            null
        } ?: queryFirstFileId(accessToken, "name='${escapeQuery(fileName)}' and trashed=false")
            ?: throw IOException("No $fileName backup found in your Google Drive yet.")

        val url = "$FILES_ENDPOINT/$fileId?alt=media"
        val (code, body) = CloudOAuthPkce.executeHttpJson(
            urlStr = url,
            method = "GET",
            bearerToken = accessToken
        )
        checkHttpStatus(code, body, "download Google Drive backup")
        body
    }

    private fun findOrCreateFolder(accessToken: String, folderName: String): String {
        val q = "name='${escapeQuery(folderName)}' and mimeType='$FOLDER_MIME' and trashed=false"
        queryFirstFileId(accessToken, q)?.let { return it }

        val meta = JSONObject().apply {
            put("name", folderName)
            put("mimeType", FOLDER_MIME)
        }.toString()
        val (code, body) = CloudOAuthPkce.executeHttpJson(
            urlStr = "$FILES_ENDPOINT?fields=id",
            method = "POST",
            bearerToken = accessToken,
            contentType = "application/json; charset=UTF-8",
            bodyBytes = meta.toByteArray(Charsets.UTF_8)
        )
        checkHttpStatus(code, body, "create Drive folder")
        return JSONObject(body).getString("id")
    }

    private fun findFileInFolder(accessToken: String, folderId: String, fileName: String): String? {
        val q = "name='${escapeQuery(fileName)}' and '${escapeQuery(folderId)}' in parents and trashed=false"
        return queryFirstFileId(accessToken, q)
    }

    private fun queryFirstFileId(accessToken: String, query: String): String? {
        val encodedQ = URLEncoder.encode(query, "UTF-8")
        val url = "$FILES_ENDPOINT?q=$encodedQ&spaces=drive&fields=files(id,name,modifiedTime)&orderBy=modifiedTime%20desc"
        val (code, body) = CloudOAuthPkce.executeHttpJson(
            urlStr = url,
            method = "GET",
            bearerToken = accessToken
        )
        checkHttpStatus(code, body, "search Google Drive")
        return parseFirstFileId(body)
    }

    private fun updateExistingFile(accessToken: String, fileId: String, jsonText: String): String {
        val url = "$UPLOAD_ENDPOINT/$fileId?uploadType=media&fields=id"
        val (code, body) = CloudOAuthPkce.executeHttpJson(
            urlStr = url,
            method = "PATCH",
            bearerToken = accessToken,
            contentType = "application/json; charset=UTF-8",
            bodyBytes = jsonText.toByteArray(Charsets.UTF_8)
        )
        checkHttpStatus(code, body, "update Google Drive backup")
        return JSONObject(body).optString("id", fileId)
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
        val (code, body) = CloudOAuthPkce.executeHttpJson(
            urlStr = "$UPLOAD_ENDPOINT?uploadType=multipart&fields=id",
            method = "POST",
            bearerToken = accessToken,
            contentType = "multipart/related; boundary=$boundary",
            bodyBytes = multipartBody
        )
        checkHttpStatus(code, body, "upload Google Drive backup")
        return JSONObject(body).getString("id")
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

    private fun checkHttpStatus(code: Int, body: String, action: String) {
        if (code == 401) {
            throw CloudUnauthorizedException("Google authorization expired while trying to $action.")
        }
        if (code !in 200..299) {
            val detail = runCatching {
                JSONObject(body).optJSONObject("error")?.optString("message")
            }.getOrNull()?.takeIf { it.isNotBlank() }
            throw IOException(detail ?: "Google Drive HTTP $code during $action")
        }
    }

    private fun escapeQuery(value: String): String = value.replace("\\", "\\\\").replace("'", "\\'")
}
