package com.batterytracker.ui.settings

import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.fragment.app.setFragmentResult
import androidx.lifecycle.lifecycleScope
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.BottomSheetCloudSyncBinding
import com.batterytracker.databinding.ItemCloudAccountBinding
import com.batterytracker.sync.CloudOAuthPkce
import com.batterytracker.sync.CloudPermissionException
import com.batterytracker.sync.CloudUnauthorizedException
import com.batterytracker.sync.DeviceCloudAccount
import com.batterytracker.sync.DeviceTokenResult
import com.batterytracker.sync.OneDriveApiClient
import com.batterytracker.sync.PhoneAccountDiscovery
import com.batterytracker.sync.SyncBackupManager
import com.batterytracker.sync.SyncProvider
import com.batterytracker.sync.TokenErrorKind
import com.batterytracker.sync.TokenRefreshResult
import com.batterytracker.utils.MotionUtils
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-app Bottom Sheet for Google Drive and Microsoft OneDrive Cloud Sync / Restore.
 * Inspects signed-in accounts on the phone, handles account login/signup/consent in-app,
 * and uploads or restores directly via REST APIs without opening Android's file manager.
 */
class CloudSyncBottomSheet : BottomSheetDialogFragment() {

    enum class Mode { SYNC, RESTORE }

    private var _binding: BottomSheetCloudSyncBinding? = null
    private val binding get() = _binding!!

    private lateinit var provider: SyncProvider
    private lateinit var mode: Mode
    private lateinit var repository: ChargeRepository

    private var pendingConsentEmail: String = ""
    private var accountsBeforeSystemAdd: Set<String> = emptySet()

    private val chooseAccountLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (!isAdded) return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            val name = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            val type = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE)
                ?: if (provider == SyncProvider.GOOGLE_DRIVE) PhoneAccountDiscovery.TYPE_GOOGLE else ""
            if (!name.isNullOrBlank()) {
                val chosen = DeviceCloudAccount(name, type)
                PhoneAccountDiscovery.saveSelectedAccount(requireContext(), provider, chosen)
                refreshUi()
                if (provider == SyncProvider.GOOGLE_DRIVE) {
                    executeGoogleDriveOperation(name)
                } else {
                    launchMicrosoftOAuthLogin(loginHint = name)
                }
                return@registerForActivityResult
            }
        } else {
            showStatusMessage("${provider.displayName} account selection cancelled.")
        }
        refreshUi()
    }

    private val consentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (!isAdded) return@registerForActivityResult
        val accountEmail = pendingConsentEmail
        pendingConsentEmail = ""
        if (result.resultCode == Activity.RESULT_OK && accountEmail.isNotBlank()) {
            executeGoogleDriveOperation(accountEmail)
        } else {
            PhoneAccountDiscovery.clearVerifiedAccount(requireContext(), SyncProvider.GOOGLE_DRIVE)
            setBusy(false)
            showStatusMessage("Google Drive permission was cancelled or denied.")
        }
    }

    private val addAccountLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (!isAdded) return@registerForActivityResult
        val ctx = requireContext()
        val after = PhoneAccountDiscovery.getDeviceAccounts(ctx, provider)
        val newlyAdded = after.firstOrNull { it.name !in accountsBeforeSystemAdd }
        accountsBeforeSystemAdd = emptySet()
        if (newlyAdded != null) {
            PhoneAccountDiscovery.saveSelectedAccount(ctx, provider, newlyAdded)
            refreshUi()
            if (provider == SyncProvider.GOOGLE_DRIVE) {
                executeGoogleDriveOperation(newlyAdded.name)
                return@registerForActivityResult
            }
        }
        refreshUi()
        if (provider == SyncProvider.GOOGLE_DRIVE && newlyAdded == null) {
            showStatusMessage("No new Google account added. Pick an existing account below if available.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = requireArguments()
        val key = args.getString(ARG_PROVIDER_KEY) ?: SyncProvider.GOOGLE_DRIVE.key
        provider = SyncProvider.values().firstOrNull { it.key == key } ?: SyncProvider.GOOGLE_DRIVE
        mode = if (args.getString(ARG_MODE) == Mode.RESTORE.name) Mode.RESTORE else Mode.SYNC
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetCloudSyncBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val db = ChargeDatabase.getInstance(requireContext())
        repository = ChargeRepository(
            db.chargeSessionDao(),
            db.chargeTelemetryDao(),
            db.batteryUsageDao(),
            db
        )

        childFragmentManager.setFragmentResultListener(
            CloudOAuthDialogFragment.RESULT_KEY_OAUTH,
            viewLifecycleOwner
        ) { _, bundle ->
            val err = bundle.getString(CloudOAuthDialogFragment.EXTRA_ERROR)
            val code = bundle.getString(CloudOAuthDialogFragment.EXTRA_AUTH_CODE)
            val verifier = bundle.getString(CloudOAuthDialogFragment.EXTRA_CODE_VERIFIER).orEmpty()
            val clientId = bundle.getString(CloudOAuthDialogFragment.EXTRA_CLIENT_ID).orEmpty()
            if (!err.isNullOrBlank()) {
                setBusy(false)
                showStatusMessage(err)
            } else if (!code.isNullOrBlank()) {
                completeOAuthCodeExchange(clientId, code, verifier)
            }
        }

        setupStaticUi()
        refreshUi()
    }

    private fun setupStaticUi() {
        MotionUtils.applyTactilePress(binding.btnCloudPrimaryAction)
        MotionUtils.applyTactilePress(binding.btnPickPhoneAccount)
        MotionUtils.applyTactilePress(binding.btnCloudSigninSignup)

        val isGoogle = provider == SyncProvider.GOOGLE_DRIVE
        binding.ivCloudLogo.setImageResource(
            if (isGoogle) R.drawable.ic_logo_gdrive else R.drawable.ic_logo_onedrive
        )

        val verb = if (mode == Mode.RESTORE) "Restore" else "Sync"
        binding.tvCloudTitle.text = if (isGoogle) "Google Drive $verb" else "OneDrive $verb"
        binding.tvCloudSubtitle.text = if (mode == Mode.RESTORE) {
            "Restore backup directly from ${provider.displayName} in-app"
        } else {
            "Direct cloud backup to BatteryTracker/${if (isGoogle) "BatteryStats_Backup.json" else "BatteryStats_Backup.json"}"
        }

        binding.tvOauthConfigHint.text = if (isGoogle) {
            val sha1 = PhoneAccountDiscovery.getApkSigningSha1(requireContext()) ?: "unknown"
            "Google Drive uses signed-in phone Google accounts via Google Play Services " +
                "(package: ${requireContext().packageName}, SHA-1: $sha1). " +
                "Optionally set a Desktop/Native Google OAuth Client ID below for system-browser PKCE fallback."
        } else {
            "OneDrive Graph API requires a Microsoft Azure App Registration Client ID " +
                "(Mobile/Desktop redirect: ${CloudOAuthPkce.REDIRECT_URI})."
        }

        binding.etOauthClientId.setText(CloudOAuthPkce.getConfiguredClientId(requireContext(), provider))

        binding.btnSaveClientId.setOnClickListener {
            val entered = binding.etOauthClientId.text?.toString()?.trim().orEmpty()
            CloudOAuthPkce.saveCustomClientId(requireContext(), provider, entered)
            Snackbar.make(binding.root, "Saved ${provider.displayName} Client ID", Snackbar.LENGTH_SHORT).show()
            binding.llOauthConfig.visibility = View.GONE
            refreshUi()
        }

        binding.btnCloudSignOut.setOnClickListener {
            CloudOAuthPkce.clearSession(requireContext(), provider)
            PhoneAccountDiscovery.clearSelectedAccount(requireContext(), provider)
            SyncBackupManager.clearCloudHistory(requireContext(), provider)
            notifyParentUpdated(null)
            refreshUi()
            showStatusMessage("${provider.displayName} account unlinked.")
        }

        binding.btnPickPhoneAccount.setOnClickListener {
            launchPhoneAccountPicker()
        }

        binding.btnCloudSigninSignup.setOnClickListener {
            if (isGoogle) {
                launchGoogleSignInOrAddAccount()
            } else {
                val hint = PhoneAccountDiscovery.getSelectedAccount(requireContext(), provider)?.name
                launchMicrosoftOAuthLogin(loginHint = hint)
            }
        }

        binding.btnCloudPrimaryAction.setOnClickListener {
            onPrimaryActionClicked()
        }
    }

    private fun refreshUi() {
        val ctx = context ?: return
        val b = _binding ?: return

        val oauthSession = CloudOAuthPkce.getSession(ctx, provider)
        val selectedAccount = PhoneAccountDiscovery.getSelectedAccount(ctx, provider)
        val verifiedEmail = PhoneAccountDiscovery.getVerifiedEmail(ctx, provider)
        val phoneAccounts = PhoneAccountDiscovery.getDeviceAccounts(ctx, provider)

        val effectiveEmail = oauthSession?.accountEmail?.takeIf { it.isNotBlank() }
            ?: selectedAccount?.name
            ?: phoneAccounts.firstOrNull()?.name

        if (selectedAccount == null && oauthSession == null && phoneAccounts.size == 1) {
            PhoneAccountDiscovery.saveSelectedAccount(ctx, provider, phoneAccounts.first())
        }

        val lastSync = SyncBackupManager.getLastSyncTime(ctx, provider)
        val isVerifiedConnection = oauthSession != null ||
            (!verifiedEmail.isNullOrBlank() && verifiedEmail.equals(effectiveEmail, ignoreCase = true)) ||
            (lastSync > 0L && !effectiveEmail.isNullOrBlank())

        b.btnCloudSignOut.visibility =
            if (oauthSession != null || selectedAccount != null) View.VISIBLE else View.GONE

        b.tvCloudStatusDetail.text = buildStatusSummary(
            oauthEmail = oauthSession?.accountEmail,
            selectedEmail = selectedAccount?.name,
            verifiedEmail = verifiedEmail,
            visibleCount = phoneAccounts.size,
            lastSyncMs = lastSync
        )

        b.btnCloudPrimaryAction.text = when {
            mode == Mode.RESTORE && isVerifiedConnection && effectiveEmail != null ->
                "Restore from ${provider.displayName} ($effectiveEmail)"
            mode == Mode.RESTORE && effectiveEmail != null ->
                "Authorize & Restore ($effectiveEmail)"
            mode == Mode.RESTORE -> "Connect & Restore from ${provider.displayName}"
            isVerifiedConnection && effectiveEmail != null -> "Sync Now ($effectiveEmail)"
            effectiveEmail != null -> "Authorize Drive & Sync ($effectiveEmail)"
            else -> "Sign in & Sync to ${provider.displayName}"
        }

        b.btnCloudSigninSignup.text = if (provider == SyncProvider.GOOGLE_DRIVE) {
            "Sign in / Add Google Account"
        } else {
            if (oauthSession != null) "Switch Microsoft Account" else "Sign in / Create Microsoft Account"
        }

        renderPhoneAccountsList(phoneAccounts, effectiveEmail)
    }

    private fun buildStatusSummary(
        oauthEmail: String?,
        selectedEmail: String?,
        verifiedEmail: String?,
        visibleCount: Int,
        lastSyncMs: Long
    ): String {
        val syncNote = if (lastSyncMs > 0L) " • ${SyncBackupManager.formatLastSync(lastSyncMs)}" else ""
        return when {
            !oauthEmail.isNullOrBlank() -> "Signed in as $oauthEmail$syncNote"
            !verifiedEmail.isNullOrBlank() && verifiedEmail.equals(selectedEmail, ignoreCase = true) ->
                "Connected: $verifiedEmail$syncNote"
            !selectedEmail.isNullOrBlank() ->
                "Selected account: $selectedEmail$syncNote • Drive permission needed on sync"
            visibleCount > 0 -> "$visibleCount ${provider.displayName} account(s) found on phone — tap one below"
            else -> "No ${provider.displayName} account linked yet. Pick an account on your phone or add one."
        }
    }

    private fun renderPhoneAccountsList(
        accounts: List<DeviceCloudAccount>,
        activeEmail: String?
    ) {
        val ctx = requireContext()
        val container = binding.llPhoneAccountsContainer
        container.removeAllViews()

        if (accounts.isEmpty()) {
            binding.tvNoPhoneAccounts.visibility = View.VISIBLE
            return
        }
        binding.tvNoPhoneAccounts.visibility = View.GONE

        val greenColor = MaterialColors.getColor(binding.root, R.attr.btAccentGreen)
        val subtleStroke = MaterialColors.getColor(binding.root, R.attr.btStrokeSubtle)

        accounts.forEach { acc ->
            val itemBinding = ItemCloudAccountBinding.inflate(layoutInflater, container, false)
            itemBinding.ivAccountBadge.setImageResource(
                if (provider == SyncProvider.GOOGLE_DRIVE) R.drawable.ic_logo_gdrive else R.drawable.ic_logo_onedrive
            )
            itemBinding.tvAccountEmail.text = acc.name
            itemBinding.tvAccountSource.text = "Logged in on phone (${acc.type})"

            val isSelected = acc.name.equals(activeEmail, ignoreCase = true)
            itemBinding.tvAccountSelectedPill.visibility = if (isSelected) View.VISIBLE else View.GONE
            itemBinding.cardAccountItem.strokeColor = if (isSelected) greenColor else subtleStroke
            itemBinding.cardAccountItem.strokeWidth = if (isSelected) 3 else 1

            itemBinding.cardAccountItem.setOnClickListener {
                PhoneAccountDiscovery.saveSelectedAccount(ctx, provider, acc)
                refreshUi()
            }
            container.addView(itemBinding.root)
        }
    }

    private fun onPrimaryActionClicked() {
        val ctx = requireContext()
        val existingOAuth = CloudOAuthPkce.getSession(ctx, provider)
        if (existingOAuth != null) {
            executeOAuthCloudOperation(existingOAuth.accountEmail)
            return
        }

        if (provider == SyncProvider.GOOGLE_DRIVE) {
            val selectedEmail = PhoneAccountDiscovery.getSelectedAccount(ctx, provider)?.name
                ?: PhoneAccountDiscovery.getDeviceAccounts(ctx, provider).firstOrNull()?.name
            if (!selectedEmail.isNullOrBlank()) {
                executeGoogleDriveOperation(selectedEmail)
            } else {
                launchPhoneAccountPicker()
            }
        } else {
            val hint = PhoneAccountDiscovery.getSelectedAccount(ctx, provider)?.name
                ?: PhoneAccountDiscovery.getDeviceAccounts(ctx, provider).firstOrNull()?.name
            launchMicrosoftOAuthLogin(loginHint = hint)
        }
    }

    private fun launchPhoneAccountPicker() {
        val ctx = requireContext()
        val pickerIntent = PhoneAccountDiscovery.buildChoosePhoneAccountIntent(ctx, provider)
        if (pickerIntent != null) {
            chooseAccountLauncher.launch(pickerIntent)
        } else {
            if (provider == SyncProvider.GOOGLE_DRIVE) {
                showStatusMessage(
                    "No Google account authenticator detected on this device. Install/enable Google Play Services or configure an OAuth Client ID below."
                )
            } else {
                showStatusMessage(
                    "No OneDrive/Microsoft account provider on phone — use 'Sign in / Create Microsoft Account' below."
                )
            }
        }
    }

    private fun launchGoogleSignInOrAddAccount() {
        val ctx = requireContext()
        val hasPlayServices = PhoneAccountDiscovery.hasProviderAuthenticator(ctx, SyncProvider.GOOGLE_DRIVE)
        val addIntent = PhoneAccountDiscovery.buildAddSystemAccountIntent(ctx, SyncProvider.GOOGLE_DRIVE)
        val clientId = CloudOAuthPkce.getConfiguredClientId(ctx, SyncProvider.GOOGLE_DRIVE)

        if (hasPlayServices && addIntent != null) {
            accountsBeforeSystemAdd = PhoneAccountDiscovery.getDeviceAccounts(ctx, SyncProvider.GOOGLE_DRIVE)
                .map { it.name }
                .toSet()
            addAccountLauncher.launch(addIntent)
            return
        }

        if (clientId.isNotBlank()) {
            launchGoogleExternalBrowserPkce(clientId)
            return
        }

        if (!hasPlayServices) {
            binding.llOauthConfig.visibility = View.VISIBLE
            showStatusMessage(
                "Google Play Services is unavailable or disabled on this device. Install Google Play Services or enter a Google Desktop OAuth Client ID below."
            )
        } else {
            launchPhoneAccountPicker()
        }
    }

    private fun launchGoogleExternalBrowserPkce(clientId: String) {
        val ctx = requireContext()
        setBusy(true, "Opening Google sign-in in system browser...")
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    CloudOAuthPkce.LoopbackOAuthReceiver().use { receiver ->
                        val verifier = CloudOAuthPkce.generateCodeVerifier()
                        val challenge = CloudOAuthPkce.generateCodeChallenge(verifier)
                        val state = CloudOAuthPkce.generateState()
                        val hint = PhoneAccountDiscovery.getSelectedAccount(ctx, SyncProvider.GOOGLE_DRIVE)?.name
                        val authUrl = CloudOAuthPkce.buildAuthorizeUrl(
                            provider = SyncProvider.GOOGLE_DRIVE,
                            clientId = clientId,
                            codeChallenge = challenge,
                            loginHint = hint,
                            redirectUri = receiver.redirectUri,
                            state = state
                        )
                        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                            addCategory(Intent.CATEGORY_BROWSABLE)
                        }
                        withContext(Dispatchers.Main) {
                            startActivity(browserIntent)
                        }
                        val redirectUrl = receiver.awaitRedirectUrl()
                        val code = CloudOAuthPkce.extractAuthCodeFromRedirect(
                            url = redirectUrl,
                            expectedRedirectUri = receiver.redirectUri,
                            expectedState = state
                        )?.getOrThrow()
                            ?: throw IllegalStateException("Google sign-in did not complete.")
                        CloudOAuthPkce.exchangeAuthCode(
                            context = ctx,
                            provider = SyncProvider.GOOGLE_DRIVE,
                            clientId = clientId,
                            code = code,
                            codeVerifier = verifier,
                            redirectUri = receiver.redirectUri
                        )
                    }
                }
            }
            if (_binding == null) return@launch
            outcome.onSuccess { session ->
                if (session.accountEmail.isNotBlank()) {
                    PhoneAccountDiscovery.markAccountVerified(ctx, SyncProvider.GOOGLE_DRIVE, session.accountEmail)
                }
                refreshUi()
                performDirectDriveTransfer(
                    accessToken = session.accessToken,
                    accountEmail = session.accountEmail,
                    usedPkceSession = true,
                    allowAuthRetry = true
                )
            }.onFailure { err ->
                setBusy(false)
                showStatusMessage("Google sign-in failed: ${err.localizedMessage ?: "cancelled or blocked"}")
            }
        }
    }

    private fun launchMicrosoftOAuthLogin(loginHint: String?) {
        val ctx = requireContext()
        val clientId = CloudOAuthPkce.getConfiguredClientId(ctx, SyncProvider.ONEDRIVE)
        if (clientId.isBlank()) {
            binding.llOauthConfig.visibility = View.VISIBLE
            MaterialAlertDialogBuilder(ctx)
                .setTitle("OneDrive App Setup Needed")
                .setMessage(
                    "To sign in and save backups directly into Microsoft OneDrive without a file manager, " +
                        "enter a Microsoft Azure App Registration Client ID below.\n\n" +
                        "Redirect URI: ${CloudOAuthPkce.REDIRECT_URI}\n" +
                        "Scope: Files.ReadWrite User.Read offline_access"
                )
                .setPositiveButton("Enter Client ID") { _, _ ->
                    binding.llOauthConfig.visibility = View.VISIBLE
                    binding.etOauthClientId.requestFocus()
                }
                .setNegativeButton("Close", null)
                .show()
            return
        }
        val verifier = CloudOAuthPkce.generateCodeVerifier()
        val challenge = CloudOAuthPkce.generateCodeChallenge(verifier)
        val url = CloudOAuthPkce.buildAuthorizeUrl(
            provider = SyncProvider.ONEDRIVE,
            clientId = clientId,
            codeChallenge = challenge,
            loginHint = loginHint
        )
        CloudOAuthDialogFragment.newInstance(SyncProvider.ONEDRIVE, url, verifier, clientId)
            .show(childFragmentManager, "oauth_dialog")
    }

    private fun completeOAuthCodeExchange(clientId: String, code: String, codeVerifier: String) {
        val ctx = requireContext()
        setBusy(true, "Completing ${provider.displayName} sign-in...")
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = runCatching {
                val session = CloudOAuthPkce.exchangeAuthCode(ctx, provider, clientId, code, codeVerifier)
                val email = if (provider == SyncProvider.ONEDRIVE) {
                    OneDriveApiClient.fetchUserEmail(session.accessToken)
                } else {
                    PhoneAccountDiscovery.getSelectedAccount(ctx, provider)?.name.orEmpty()
                }
                val finalSession = session.copy(accountEmail = email)
                CloudOAuthPkce.saveSession(ctx, finalSession)
                finalSession
            }
            if (_binding == null) return@launch
            outcome.onSuccess { session ->
                refreshUi()
                executeOAuthCloudOperation(session.accountEmail)
            }.onFailure { err ->
                setBusy(false)
                showStatusMessage("Sign-in failed: ${err.localizedMessage ?: "OAuth error"}")
            }
        }
    }

    private fun executeGoogleDriveOperation(
        accountEmail: String,
        invalidateExistingToken: Boolean = false
    ) {
        val ctx = requireContext()
        setBusy(true, "Connecting to Google Drive ($accountEmail)...")
        viewLifecycleOwner.lifecycleScope.launch {
            val tokenResult = PhoneAccountDiscovery.acquireGoogleDriveToken(
                context = ctx,
                accountName = accountEmail,
                invalidateExistingToken = invalidateExistingToken
            )
            if (_binding == null) return@launch

            when (tokenResult) {
                is DeviceTokenResult.NeedsConsent -> {
                    pendingConsentEmail = accountEmail
                    setBusy(true, "Awaiting Google Drive permission...")
                    consentLauncher.launch(tokenResult.consentIntent)
                }
                is DeviceTokenResult.Unavailable -> {
                    setBusy(false)
                    if (tokenResult.kind == TokenErrorKind.UNREGISTERED_APP) {
                        binding.llOauthConfig.visibility = View.VISIBLE
                        val sha1 = PhoneAccountDiscovery.getApkSigningSha1(ctx) ?: "unknown"
                        showStatusMessage(
                            "Google Cloud Android OAuth client missing/mismatched for package '${ctx.packageName}' (SHA-1: $sha1). Register it in Google Cloud Console."
                        )
                    } else {
                        showStatusMessage(tokenResult.reason)
                    }
                }
                is DeviceTokenResult.Success -> {
                    performDirectDriveTransfer(
                        accessToken = tokenResult.accessToken,
                        accountEmail = accountEmail,
                        usedPkceSession = false,
                        allowAuthRetry = !invalidateExistingToken
                    )
                }
            }
        }
    }

    private fun executeOAuthCloudOperation(accountEmail: String) {
        val ctx = requireContext()
        setBusy(true, if (mode == Mode.RESTORE) "Checking ${provider.displayName} session..." else "Checking ${provider.displayName} session...")
        viewLifecycleOwner.lifecycleScope.launch {
            when (val refreshResult = CloudOAuthPkce.ensureFreshSessionResult(ctx, provider)) {
                is TokenRefreshResult.Success -> {
                    val session = refreshResult.session
                    if (_binding == null) return@launch
                    val email = session.accountEmail.ifBlank { accountEmail }
                    if (provider == SyncProvider.GOOGLE_DRIVE) {
                        performDirectDriveTransfer(
                            accessToken = session.accessToken,
                            accountEmail = email,
                            usedPkceSession = true,
                            allowAuthRetry = true
                        )
                    } else {
                        performDirectOneDriveTransfer(session.accessToken, email)
                    }
                }
                is TokenRefreshResult.TransientError -> {
                    if (_binding == null) return@launch
                    setBusy(false)
                    showStatusMessage("${refreshResult.reason}. Check your connection and try again.")
                }
                is TokenRefreshResult.Revoked, TokenRefreshResult.MissingSession -> {
                    if (_binding == null) return@launch
                    CloudOAuthPkce.clearSession(ctx, provider)
                    PhoneAccountDiscovery.clearVerifiedAccount(ctx, provider)
                    setBusy(false)
                    refreshUi()
                    showStatusMessage("${provider.displayName} session expired or was revoked — please sign in again.")
                }
            }
        }
    }

    private suspend fun performDirectDriveTransfer(
        accessToken: String,
        accountEmail: String,
        usedPkceSession: Boolean = false,
        allowAuthRetry: Boolean = true
    ) {
        val ctx = context ?: return
        val progressCb: (String) -> Unit = { stepMsg ->
            binding.root.post {
                if (_binding != null) {
                    setBusy(true, stepMsg)
                }
            }
        }
        val outcome = runCatching {
            if (mode == Mode.RESTORE) {
                SyncBackupManager.restoreFromGoogleDrive(accessToken, repository, progressCb)
            } else {
                SyncBackupManager.syncToGoogleDrive(ctx, repository, accessToken, accountEmail, progressCb)
            }
        }
        val err = outcome.exceptionOrNull()
        if (err is CloudUnauthorizedException && allowAuthRetry) {
            if (usedPkceSession) {
                val refreshed = CloudOAuthPkce.ensureFreshSessionResult(ctx, SyncProvider.GOOGLE_DRIVE, forceRefresh = true)
                if (_binding == null) return
                if (refreshed is TokenRefreshResult.Success) {
                    performDirectDriveTransfer(
                        accessToken = refreshed.session.accessToken,
                        accountEmail = refreshed.session.accountEmail.ifBlank { accountEmail },
                        usedPkceSession = true,
                        allowAuthRetry = false
                    )
                    return
                }
            } else if (accountEmail.isNotBlank()) {
                PhoneAccountDiscovery.invalidateGoogleDriveToken(ctx, accessToken)
                PhoneAccountDiscovery.clearVerifiedAccount(ctx, SyncProvider.GOOGLE_DRIVE)
                if (_binding == null) return
                executeGoogleDriveOperation(accountEmail, invalidateExistingToken = true)
                return
            }
        }
        if (err is CloudPermissionException && err.needsReconsent) {
            PhoneAccountDiscovery.invalidateGoogleDriveToken(ctx, accessToken)
            PhoneAccountDiscovery.clearVerifiedAccount(ctx, SyncProvider.GOOGLE_DRIVE)
        }
        handleTransferOutcome(outcome, accountEmail)
    }

    private suspend fun performDirectOneDriveTransfer(accessToken: String, accountEmail: String) {
        val ctx = context ?: return
        val outcome = runCatching {
            if (mode == Mode.RESTORE) {
                SyncBackupManager.restoreFromOneDrive(accessToken, repository)
            } else {
                SyncBackupManager.syncToOneDrive(ctx, repository, accessToken, accountEmail)
            }
        }
        handleTransferOutcome(outcome, accountEmail)
    }

    private fun handleTransferOutcome(outcome: Result<com.batterytracker.sync.SyncResult>, email: String) {
        if (_binding == null) return
        setBusy(false)
        outcome.onSuccess { res ->
            val msg = if (mode == Mode.RESTORE) {
                "Restored ${res.sessionCount} sessions (+${res.telemetryCount} samples) from ${provider.displayName}"
            } else {
                val suffix = if (email.isNotBlank()) " ($email)" else ""
                "Synced ${res.sessionCount} sessions directly to ${provider.displayName}$suffix"
            }
            notifyParentUpdated(msg)
            dismissAllowingStateLoss()
        }.onFailure { err ->
            if (err is CloudUnauthorizedException) {
                CloudOAuthPkce.clearSession(requireContext(), provider)
            }
            refreshUi()
            showStatusMessage(err.localizedMessage ?: "${provider.displayName} sync failed.")
        }
    }

    private fun notifyParentUpdated(message: String?) {
        setFragmentResult(
            RESULT_CLOUD_SYNC_UPDATED,
            bundleOf(
                EXTRA_MESSAGE to message
            )
        )
    }

    private fun setBusy(busy: Boolean, message: String? = null) {
        val b = _binding ?: return
        b.progressCloudSync.visibility = if (busy) View.VISIBLE else View.GONE
        b.btnCloudPrimaryAction.isEnabled = !busy
        b.btnPickPhoneAccount.isEnabled = !busy
        b.btnCloudSigninSignup.isEnabled = !busy
        if (!message.isNullOrBlank()) {
            b.tvCloudStatusDetail.text = message
        }
    }

    private fun showStatusMessage(msg: String) {
        val b = _binding ?: return
        b.tvCloudStatusDetail.text = msg
        Snackbar.make(b.root, msg, Snackbar.LENGTH_LONG).show()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val TAG = "CloudSyncBottomSheet"
        const val RESULT_CLOUD_SYNC_UPDATED = "cloud_sync_updated"
        const val EXTRA_MESSAGE = "message"

        private const val ARG_PROVIDER_KEY = "arg_provider_key"
        private const val ARG_MODE = "arg_mode"

        fun newInstance(provider: SyncProvider, mode: Mode = Mode.SYNC): CloudSyncBottomSheet {
            return CloudSyncBottomSheet().apply {
                arguments = bundleOf(
                    ARG_PROVIDER_KEY to provider.key,
                    ARG_MODE to mode.name
                )
            }
        }
    }
}
