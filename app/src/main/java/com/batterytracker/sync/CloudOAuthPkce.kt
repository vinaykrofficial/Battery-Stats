package com.batterytracker.sync

import android.content.Context
import com.batterytracker.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Stored OAuth session for cloud sync providers.
 */
data class CloudOAuthSession(
    val provider: SyncProvider,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
    val accountEmail: String
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAtMs > 0L && nowMs >= (expiresAtMs - 60_000L)
}

/**
 * Result of validating/refreshing an OAuth session.
 */
sealed class TokenRefreshResult {
    data class Success(val session: CloudOAuthSession) : TokenRefreshResult()
    data class Revoked(val reason: String) : TokenRefreshResult()
    data class TransientError(val reason: String) : TokenRefreshResult()
    object MissingSession : TokenRefreshResult()
}

/**
 * Typed exception for OAuth HTTP failures distinguishing revoked/invalid grants from transient IO errors.
 */
class OAuthHttpException(
    val statusCode: Int,
    val errorCode: String,
    message: String
) : IOException(message) {
    val isPermanentAuthFailure: Boolean
        get() = statusCode == 401 ||
            errorCode.equals("invalid_grant", ignoreCase = true) ||
            errorCode.equals("invalid_client", ignoreCase = true) ||
            errorCode.equals("unauthorized_client", ignoreCase = true) ||
            errorCode.equals("access_denied", ignoreCase = true)
}

/**
 * Pure RFC 7636 PKCE + OAuth 2.0 helper and token store for Google Drive and Microsoft OneDrive.
 * Keeps authentication completely inside the app or system browser with zero external file manager redirection.
 */
object CloudOAuthPkce {

    const val REDIRECT_URI = "http://localhost/batterytracker-oauth"

    private const val PREFS_NAME = "battery_tracker_cloud_tokens"
    private const val KEY_CLIENT_ID_PREFIX = "oauth_client_id_"
    private const val KEY_ACCESS_PREFIX = "oauth_access_"
    private const val KEY_REFRESH_PREFIX = "oauth_refresh_"
    private const val KEY_EXPIRES_PREFIX = "oauth_expires_"
    private const val KEY_EMAIL_PREFIX = "oauth_email_"

    private const val GOOGLE_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    private const val GOOGLE_USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v3/userinfo"
    private const val GOOGLE_SCOPE =
        "https://www.googleapis.com/auth/drive.file email profile"

    private const val MS_AUTH_ENDPOINT =
        "https://login.microsoftonline.com/common/oauth2/v2.0/authorize"
    private const val MS_TOKEN_ENDPOINT =
        "https://login.microsoftonline.com/common/oauth2/v2.0/token"
    private const val MS_SCOPE = "Files.ReadWrite User.Read offline_access"

    internal var httpExecutor: (
        urlStr: String,
        method: String,
        bearerToken: String?,
        contentType: String?,
        bodyBytes: ByteArray?
    ) -> Pair<Int, String> = ::executeHttpJson

    internal fun resetHttpExecutor() {
        httpExecutor = ::executeHttpJson
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getConfiguredClientId(context: Context, provider: SyncProvider): String {
        val custom = prefs(context).getString(KEY_CLIENT_ID_PREFIX + provider.key, "")?.trim().orEmpty()
        if (custom.isNotEmpty()) return custom
        return when (provider) {
            SyncProvider.GOOGLE_DRIVE -> BuildConfig.GDRIVE_CLIENT_ID.trim()
            SyncProvider.ONEDRIVE -> BuildConfig.ONEDRIVE_CLIENT_ID.trim()
            SyncProvider.LOCAL -> ""
        }
    }

    fun saveCustomClientId(context: Context, provider: SyncProvider, clientId: String) {
        prefs(context).edit()
            .putString(KEY_CLIENT_ID_PREFIX + provider.key, clientId.trim())
            .apply()
    }

    fun getSession(context: Context, provider: SyncProvider): CloudOAuthSession? {
        val p = prefs(context)
        val access = p.getString(KEY_ACCESS_PREFIX + provider.key, null) ?: return null
        return CloudOAuthSession(
            provider = provider,
            accessToken = access,
            refreshToken = p.getString(KEY_REFRESH_PREFIX + provider.key, "").orEmpty(),
            expiresAtMs = p.getLong(KEY_EXPIRES_PREFIX + provider.key, 0L),
            accountEmail = p.getString(KEY_EMAIL_PREFIX + provider.key, "").orEmpty()
        )
    }

    fun saveSession(context: Context, session: CloudOAuthSession) {
        prefs(context).edit()
            .putString(KEY_ACCESS_PREFIX + session.provider.key, session.accessToken)
            .putString(KEY_REFRESH_PREFIX + session.provider.key, session.refreshToken)
            .putLong(KEY_EXPIRES_PREFIX + session.provider.key, session.expiresAtMs)
            .putString(KEY_EMAIL_PREFIX + session.provider.key, session.accountEmail)
            .apply()
    }

    fun clearSession(context: Context, provider: SyncProvider) {
        prefs(context).edit()
            .remove(KEY_ACCESS_PREFIX + provider.key)
            .remove(KEY_REFRESH_PREFIX + provider.key)
            .remove(KEY_EXPIRES_PREFIX + provider.key)
            .remove(KEY_EMAIL_PREFIX + provider.key)
            .apply()
    }

    fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return base64UrlNoPadding(bytes)
    }

    fun generateState(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return base64UrlNoPadding(bytes)
    }

    fun generateCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return base64UrlNoPadding(digest)
    }

    fun buildAuthorizeUrl(
        provider: SyncProvider,
        clientId: String,
        codeChallenge: String,
        loginHint: String? = null,
        redirectUri: String = REDIRECT_URI,
        state: String? = null
    ): String {
        require(clientId.isNotBlank()) { "OAuth Client ID must not be blank" }
        val base = when (provider) {
            SyncProvider.GOOGLE_DRIVE -> GOOGLE_AUTH_ENDPOINT
            SyncProvider.ONEDRIVE -> MS_AUTH_ENDPOINT
            SyncProvider.LOCAL -> throw IllegalArgumentException("Local provider has no OAuth endpoint")
        }
        val scope = when (provider) {
            SyncProvider.GOOGLE_DRIVE -> GOOGLE_SCOPE
            SyncProvider.ONEDRIVE -> MS_SCOPE
            SyncProvider.LOCAL -> ""
        }
        val params = linkedMapOf(
            "client_id" to clientId.trim(),
            "response_type" to "code",
            "redirect_uri" to redirectUri,
            "scope" to scope,
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
            "prompt" to "select_account"
        )
        if (!state.isNullOrBlank()) {
            params["state"] = state
        }
        if (!loginHint.isNullOrBlank()) {
            params["login_hint"] = loginHint
        }
        if (provider == SyncProvider.GOOGLE_DRIVE) {
            params["access_type"] = "offline"
        }
        val query = params.entries.joinToString("&") { (k, v) ->
            "${enc(k)}=${enc(v)}"
        }
        return "$base?$query"
    }

    fun extractAuthCodeFromRedirect(
        url: String,
        expectedRedirectUri: String = REDIRECT_URI,
        expectedState: String? = null
    ): Result<String>? {
        if (!url.startsWith(expectedRedirectUri)) return null
        val rawQuery = runCatching { URI(url).rawQuery }.getOrNull().orEmpty()
        val params = parseQueryString(rawQuery)
        if (!expectedState.isNullOrBlank()) {
            val actualState = params["state"].orEmpty()
            if (actualState != expectedState) {
                return Result.failure(IllegalStateException("OAuth state mismatch; sign-in rejected."))
            }
        }
        val error = params["error"]
        if (!error.isNullOrBlank()) {
            val desc = params["error_description"] ?: error
            return Result.failure(IllegalStateException(desc))
        }
        val code = params["code"]
        return if (!code.isNullOrBlank()) {
            Result.success(code)
        } else {
            Result.failure(IllegalStateException("Authorization response missing code"))
        }
    }

    private fun parseQueryString(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    suspend fun exchangeAuthCode(
        context: Context,
        provider: SyncProvider,
        clientId: String,
        code: String,
        codeVerifier: String,
        redirectUri: String = REDIRECT_URI
    ): CloudOAuthSession = withContext(Dispatchers.IO) {
        if (clientId.isBlank()) {
            throw IllegalStateException("Missing ${provider.displayName} OAuth Client ID.")
        }
        val form = linkedMapOf(
            "client_id" to clientId.trim(),
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to redirectUri,
            "code_verifier" to codeVerifier
        )
        val endpoint = tokenEndpoint(provider)
        val json = postForm(endpoint, form)
        val accessToken = json.optString("access_token").takeIf { it.isNotBlank() }
            ?: throw IOException("OAuth token response missing access_token")
        val expiresInSec = json.optLong("expires_in", 3600L)
        val email = if (provider == SyncProvider.GOOGLE_DRIVE) {
            fetchGoogleUserEmail(accessToken)
        } else {
            ""
        }
        val session = CloudOAuthSession(
            provider = provider,
            accessToken = accessToken,
            refreshToken = json.optString("refresh_token", ""),
            expiresAtMs = System.currentTimeMillis() + (expiresInSec * 1000L),
            accountEmail = email
        )
        saveSession(context, session)
        session
    }

    suspend fun fetchGoogleUserEmail(accessToken: String): String = withContext(Dispatchers.IO) {
        val (code, body) = runCatching {
            httpExecutor(GOOGLE_USERINFO_ENDPOINT, "GET", accessToken, null, null)
        }.getOrNull() ?: return@withContext ""
        if (code !in 200..299) return@withContext ""
        runCatching { JSONObject(body).optString("email").orEmpty() }.getOrDefault("")
    }

    suspend fun ensureFreshAccessToken(
        context: Context,
        provider: SyncProvider
    ): CloudOAuthSession? {
        return when (val result = ensureFreshSessionResult(context, provider, forceRefresh = false)) {
            is TokenRefreshResult.Success -> result.session
            else -> null
        }
    }

    suspend fun ensureFreshSessionResult(
        context: Context,
        provider: SyncProvider,
        forceRefresh: Boolean = false
    ): TokenRefreshResult = withContext(Dispatchers.IO) {
        val current = getSession(context, provider) ?: return@withContext TokenRefreshResult.MissingSession
        if (!forceRefresh && !current.isExpired()) {
            return@withContext TokenRefreshResult.Success(current)
        }
        if (current.refreshToken.isBlank()) {
            clearSession(context, provider)
            return@withContext TokenRefreshResult.Revoked(
                "${provider.displayName} session expired and cannot refresh automatically. Please sign in again."
            )
        }
        val clientId = getConfiguredClientId(context, provider)
        if (clientId.isBlank()) {
            return@withContext TokenRefreshResult.Revoked(
                "Missing ${provider.displayName} OAuth Client ID to refresh session."
            )
        }

        val form = linkedMapOf(
            "client_id" to clientId,
            "grant_type" to "refresh_token",
            "refresh_token" to current.refreshToken,
            "scope" to if (provider == SyncProvider.GOOGLE_DRIVE) GOOGLE_SCOPE else MS_SCOPE
        )
        return@withContext try {
            val json = postForm(tokenEndpoint(provider), form)
            val accessToken = json.optString("access_token").takeIf { it.isNotBlank() }
                ?: throw OAuthHttpException(200, "invalid_response", "Refresh response missing access_token")
            val updated = current.copy(
                accessToken = accessToken,
                refreshToken = json.optString("refresh_token", current.refreshToken).ifBlank { current.refreshToken },
                expiresAtMs = System.currentTimeMillis() + (json.optLong("expires_in", 3600L) * 1000L)
            )
            saveSession(context, updated)
            TokenRefreshResult.Success(updated)
        } catch (e: OAuthHttpException) {
            if (e.isPermanentAuthFailure) {
                clearSession(context, provider)
                TokenRefreshResult.Revoked(e.localizedMessage ?: "Authorization revoked; please sign in again.")
            } else {
                TokenRefreshResult.TransientError(e.localizedMessage ?: "Temporary OAuth refresh error")
            }
        } catch (e: Exception) {
            TokenRefreshResult.TransientError(e.localizedMessage ?: "Network error while refreshing token")
        }
    }

    /**
     * Binds a local loopback socket on 127.0.0.1 for system-browser PKCE callbacks (RFC 8252).
     * Never uses embedded WebView for Google sign-in.
     */
    class LoopbackOAuthReceiver : AutoCloseable {
        private val serverSocket = ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))).apply {
            soTimeout = 180_000
        }

        val localPort: Int
            get() = serverSocket.localPort

        val redirectUri: String
            get() = "http://127.0.0.1:${serverSocket.localPort}/callback"

        fun awaitRedirectUrl(): String {
            val socket = serverSocket.accept()
            socket.use { client ->
                val reader = client.getInputStream().bufferedReader(Charsets.UTF_8)
                val requestLine = reader.readLine().orEmpty()
                val path = requestLine.split(" ").getOrNull(1) ?: "/callback"
                val html = """
                    <!DOCTYPE html>
                    <html><body style="font-family:sans-serif;text-align:center;padding:48px;">
                    <h2>BatteryTracker</h2>
                    <p>Sign-in response received. You can return to BatteryTracker now.</p>
                    </body></html>
                """.trimIndent()
                val response = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: text/html; charset=UTF-8\r\n")
                    append("Connection: close\r\n")
                    append("Content-Length: ${html.toByteArray(Charsets.UTF_8).size}\r\n\r\n")
                    append(html)
                }
                client.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                client.getOutputStream().flush()
                return "http://127.0.0.1:${serverSocket.localPort}$path"
            }
        }

        override fun close() {
            runCatching { serverSocket.close() }
        }
    }

    private fun tokenEndpoint(provider: SyncProvider): String = when (provider) {
        SyncProvider.GOOGLE_DRIVE -> GOOGLE_TOKEN_ENDPOINT
        SyncProvider.ONEDRIVE -> MS_TOKEN_ENDPOINT
        SyncProvider.LOCAL -> throw IllegalArgumentException("No token endpoint for local")
    }

    internal fun executeHttpJson(
        urlStr: String,
        method: String = "GET",
        bearerToken: String? = null,
        contentType: String? = null,
        bodyBytes: ByteArray? = null
    ): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            if (!contentType.isNullOrBlank()) {
                setRequestProperty("Content-Type", contentType)
            }
            setRequestProperty("Accept", "application/json")
            if (bodyBytes != null) {
                doOutput = true
                setFixedLengthStreamingMode(bodyBytes.size)
            }
        }
        try {
            if (bodyBytes != null) {
                conn.outputStream.use { it.write(bodyBytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun postForm(urlStr: String, form: Map<String, String>): JSONObject {
        val body = form.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        val (code, text) = try {
            httpExecutor(
                urlStr,
                "POST",
                null,
                "application/x-www-form-urlencoded",
                body.toByteArray(Charsets.UTF_8)
            )
        } catch (e: SocketTimeoutException) {
            throw IOException("Network timeout contacting OAuth server.", e)
        }
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (code !in 200..299 || json == null) {
            val errCode = json?.optString("error").orEmpty()
            val errDesc = json?.optString("error_description")?.takeIf { it.isNotBlank() }
                ?: errCode.takeIf { it.isNotBlank() }
                ?: "OAuth HTTP $code"
            throw OAuthHttpException(code, errCode, errDesc)
        }
        return json
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun base64UrlNoPadding(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
