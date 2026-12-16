package com.batterytracker.sync

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Represents a Google or Microsoft/OneDrive account signed in on this Android device.
 */
data class DeviceCloudAccount(
    val name: String,
    val type: String
)

/**
 * Outcome of trying to acquire an OAuth Bearer token via Android's [AccountManager].
 */
sealed class DeviceTokenResult {
    data class Success(val accessToken: String, val accountName: String) : DeviceTokenResult()
    data class NeedsConsent(val consentIntent: Intent, val account: Account) : DeviceTokenResult()
    data class Unavailable(val reason: String, val isUnregisteredApp: Boolean = false) : DeviceTokenResult()
}

/**
 * Discovers Google and Microsoft/OneDrive accounts signed in on the phone and acquires tokens.
 */
object PhoneAccountDiscovery {

    const val TYPE_GOOGLE = "com.google"
    const val GOOGLE_DRIVE_SCOPE = "oauth2:https://www.googleapis.com/auth/drive.file"

    private val MICROSOFT_ACCOUNT_TYPES = setOf(
        "com.microsoft.workaccount",
        "com.microsoft.msa",
        "com.microsoft.skydrive",
        "com.microsoft.office.outlook",
        "com.microsoft.teams",
        "com.live",
        "com.hotmail"
    )

    private const val PREFS_NAME = "battery_tracker_cloud_accounts"
    private const val KEY_SELECTED_NAME_PREFIX = "selected_name_"
    private const val KEY_SELECTED_TYPE_PREFIX = "selected_type_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasAccountsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.GET_ACCOUNTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Lists accounts visible to this app on the device matching [provider].
     */
    fun getDeviceAccounts(context: Context, provider: SyncProvider): List<DeviceCloudAccount> {
        val am = AccountManager.get(context)
        val rawAccounts: Array<Account> = runCatching {
            when (provider) {
                SyncProvider.GOOGLE_DRIVE -> am.getAccountsByType(TYPE_GOOGLE)
                SyncProvider.ONEDRIVE -> am.accounts.filter { acc ->
                    acc.type in MICROSOFT_ACCOUNT_TYPES ||
                        acc.type.contains("microsoft", ignoreCase = true) ||
                        acc.type.contains("onedrive", ignoreCase = true) ||
                        acc.type.contains("live", ignoreCase = true) ||
                        acc.name.endsWith("@outlook.com", ignoreCase = true) ||
                        acc.name.endsWith("@hotmail.com", ignoreCase = true) ||
                        acc.name.endsWith("@live.com", ignoreCase = true)
                }.toTypedArray()
                SyncProvider.LOCAL -> emptyArray()
            }
        }.getOrDefault(emptyArray())

        return rawAccounts
            .distinctBy { "${it.type}:${it.name}" }
            .map { DeviceCloudAccount(name = it.name, type = it.type) }
    }

    /**
     * Checks whether the device has an authenticator registered for [provider]
     * (e.g., Google Play Services or Microsoft Authenticator / OneDrive).
     */
    fun hasProviderAuthenticator(context: Context, provider: SyncProvider): Boolean {
        val am = AccountManager.get(context)
        val types = am.authenticatorTypes.map { it.type }
        return when (provider) {
            SyncProvider.GOOGLE_DRIVE -> types.any { it == TYPE_GOOGLE }
            SyncProvider.ONEDRIVE -> types.any {
                it in MICROSOFT_ACCOUNT_TYPES ||
                    it.contains("microsoft", ignoreCase = true) ||
                    it.contains("onedrive", ignoreCase = true)
            }
            SyncProvider.LOCAL -> true
        }
    }

    fun getSelectedAccount(context: Context, provider: SyncProvider): DeviceCloudAccount? {
        val p = prefs(context)
        val name = p.getString(KEY_SELECTED_NAME_PREFIX + provider.key, null) ?: return null
        val defaultType = if (provider == SyncProvider.GOOGLE_DRIVE) TYPE_GOOGLE else ""
        val type = p.getString(KEY_SELECTED_TYPE_PREFIX + provider.key, defaultType) ?: defaultType
        return DeviceCloudAccount(name = name, type = type)
    }

    fun saveSelectedAccount(context: Context, provider: SyncProvider, account: DeviceCloudAccount) {
        prefs(context).edit()
            .putString(KEY_SELECTED_NAME_PREFIX + provider.key, account.name)
            .putString(KEY_SELECTED_TYPE_PREFIX + provider.key, account.type)
            .apply()
    }

    fun clearSelectedAccount(context: Context, provider: SyncProvider) {
        prefs(context).edit()
            .remove(KEY_SELECTED_NAME_PREFIX + provider.key)
            .remove(KEY_SELECTED_TYPE_PREFIX + provider.key)
            .apply()
    }

    /**
     * Creates Android's native account picker overlay displaying signed-in accounts on the phone
     * (plus an "Add account" option) without leaving to a file manager.
     */
    @Suppress("DEPRECATION")
    fun buildChoosePhoneAccountIntent(context: Context, provider: SyncProvider): Intent? {
        val selected = getSelectedAccount(context, provider)?.let {
            Account(it.name, it.type.ifBlank { TYPE_GOOGLE })
        }
        val allowableTypes = when (provider) {
            SyncProvider.GOOGLE_DRIVE -> arrayOf(TYPE_GOOGLE)
            SyncProvider.ONEDRIVE -> MICROSOFT_ACCOUNT_TYPES.toTypedArray()
            SyncProvider.LOCAL -> return null
        }

        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            AccountManager.newChooseAccountIntent(
                selected,
                null,
                allowableTypes,
                null,
                null,
                null,
                null
            )
        } else {
            AccountManager.newChooseAccountIntent(
                selected,
                null,
                allowableTypes,
                false,
                null,
                null,
                null,
                null
            )
        }
        return if (intent.resolveActivity(context.packageManager) != null) intent else null
    }

    /**
     * Builds an intent to sign in or create an account in Android Account Settings.
     */
    fun buildAddSystemAccountIntent(context: Context, provider: SyncProvider): Intent? {
        val accountTypes = when (provider) {
            SyncProvider.GOOGLE_DRIVE -> arrayOf(TYPE_GOOGLE)
            SyncProvider.ONEDRIVE -> MICROSOFT_ACCOUNT_TYPES.toTypedArray()
            SyncProvider.LOCAL -> return null
        }
        val addIntent = Intent(Settings.ACTION_ADD_ACCOUNT).apply {
            putExtra(Settings.EXTRA_ACCOUNT_TYPES, accountTypes)
        }
        if (addIntent.resolveActivity(context.packageManager) != null) {
            return addIntent
        }
        val fallback = Intent(Settings.ACTION_ADD_ACCOUNT)
        return if (fallback.resolveActivity(context.packageManager) != null) fallback else null
    }

    /**
     * Requests a Google Drive OAuth2 access token from the phone's signed-in Google account via
     * Android [AccountManager] (Google Play Services). Never touches the file manager.
     */
    suspend fun acquireGoogleDriveToken(
        context: Context,
        accountName: String,
        invalidateExistingToken: Boolean = false
    ): DeviceTokenResult = withContext(Dispatchers.IO) {
        val am = AccountManager.get(context)
        val account = Account(accountName, TYPE_GOOGLE)

        if (invalidateExistingToken) {
            runCatching {
                val cached = am.blockingGetAuthToken(account, GOOGLE_DRIVE_SCOPE, false)
                if (!cached.isNullOrBlank()) {
                    am.invalidateAuthToken(TYPE_GOOGLE, cached)
                }
            }
        }

        try {
            val future = am.getAuthToken(
                account,
                GOOGLE_DRIVE_SCOPE,
                Bundle(),
                false,
                null,
                null
            )
            val result = future.result
            @Suppress("DEPRECATION")
            val consentIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.getParcelable(AccountManager.KEY_INTENT, Intent::class.java)
            } else {
                result.getParcelable(AccountManager.KEY_INTENT)
            }
            if (consentIntent != null) {
                return@withContext DeviceTokenResult.NeedsConsent(consentIntent, account)
            }
            val token = result.getString(AccountManager.KEY_AUTHTOKEN)
            if (!token.isNullOrBlank()) {
                return@withContext DeviceTokenResult.Success(token, accountName)
            }
            val errorMsg = result.getString(AccountManager.KEY_ERROR_MESSAGE)
                ?: "Google authorization did not return a Drive access token."
            DeviceTokenResult.Unavailable(
                reason = errorMsg,
                isUnregisteredApp = isUnregisteredError(errorMsg)
            )
        } catch (e: OperationCanceledException) {
            DeviceTokenResult.Unavailable("Google sign-in was cancelled.")
        } catch (e: AuthenticatorException) {
            val msg = e.localizedMessage ?: "Google Play Services could not authorize Google Drive."
            DeviceTokenResult.Unavailable(msg, isUnregisteredApp = isUnregisteredError(msg))
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: e.javaClass.simpleName
            DeviceTokenResult.Unavailable(msg, isUnregisteredApp = isUnregisteredError(msg))
        }
    }

    private fun isUnregisteredError(msg: String): Boolean {
        val lower = msg.lowercase()
        return lower.contains("unregistered") ||
            lower.contains("unknown") ||
            lower.contains("developer_error") ||
            lower.contains("api_not_connected") ||
            lower.contains("10:")
    }
}
