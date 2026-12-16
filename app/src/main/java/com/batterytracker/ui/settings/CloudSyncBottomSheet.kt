package com.batterytracker.ui.settings

import android.accounts.AccountManager
import android.app.Activity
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
import com.batterytracker.sync.CloudUnauthorizedException
import com.batterytracker.sync.DeviceCloudAccount
import com.batterytracker.sync.DeviceTokenResult
import com.batterytracker.sync.OneDriveApiClient
import com.batterytracker.sync.PhoneAccountDiscovery
import com.batterytracker.sync.SyncBackupManager
import com.batterytracker.sync.SyncProvider
import com.batterytracker.utils.MotionUtils
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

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
            setBusy(false)
            showStatusMessage("Google Drive authorization was cancelled.")
        }
    }

    private val addAccountLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (!isAdded) return@registerForActivityResult
        refreshUi()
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
        repository = ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao())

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
            "Optional: Android uses signed-in phone Google accounts via Google Play Services first. " +
                "You can also enter a Google Cloud OAuth Client ID for web-based OAuth."
        } else {
            "OneDrive Graph API requires a Microsoft Azure App Registration Client ID " +
                "(Mobile/Desktop redirect: ${CloudOAuthPkce.REDIRECT_URI})."
        }

        binding.etOauthClientId.setText(CloudOAuthPkce.getConfiguredClientId(requireContext(), provider))

        binding.tvToggleOauthConfig.setOnClickListener {
            binding.llOauthConfig.visibility =
                if (binding.llOauthConfig.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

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
        val phoneAccounts = PhoneAccountDiscovery.getDeviceAccounts(ctx, provider)

        val effectiveEmail = oauthSession?.accountEmail?.takeIf { it.isNotBlank() }
            ?: selectedAccount?.name
            ?: phoneAccounts.firstOrNull()?.name

        if (selectedAccount == null && oauthSession == null && phoneAccounts.size == 1) {
            PhoneAccountDiscovery.saveSelectedAccount(ctx, provider, phoneAccounts.first())
        }

        val lastSync = SyncBackupManager.getLastSyncTime(ctx, provider)
        b.btnCloudSignOut.visibility =
            if (oauthSession != null || selectedAccount != null) View.VISIBLE else View.GONE

        b.tvCloudStatusDetail.text = buildStatusSummary(oauthSession?.accountEmail, selectedAccount?.name, phoneAccounts.size, lastSync)

        b.btnCloudPrimaryAction.text = when {
            mode == Mode.RESTORE && effectiveEmail != null ->
                "Restore from ${provider.displayName} ($effectiveEmail)"
            mode == Mode.RESTORE -> "Connect & Restore from ${provider.displayName}"
            effectiveEmail != null -> "Sync Now ($effectiveEmail)"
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
        visibleCount: Int,
        lastSyncMs: Long
    ): String {
        val activeEmail = oauthEmail?.takeIf { it.isNotBlank() } ?: selectedEmail
        val syncNote = if (lastSyncMs > 0L) " • ${SyncBackupManager.formatLastSync(lastSyncMs)}" else ""
        return when {
            !oauthEmail.isNullOrBlank() -> "Signed in as $oauthEmail$syncNote"
            !selectedEmail.isNullOrBlank() -> "Phone account: $selectedEmail$syncNote"
            visibleCount > 0 -> "$visibleCount ${provider.displayName} account(s) found on phone — tap one below"
            else -> "No ${provider.displayName} account linked yet. Pick an account on your phone or sign in."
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
        val clientId = CloudOAuthPkce.getConfiguredClientId(ctx, SyncProvider.GOOGLE_DRIVE)
        val addIntent = PhoneAccountDiscovery.buildAddSystemAccountIntent(ctx, SyncProvider.GOOGLE_DRIVE)
        when {
            clientId.isNotBlank() -> {
                val verifier = CloudOAuthPkce.generateCodeVerifier()
                val challenge = CloudOAuthPkce.generateCodeChallenge(verifier)
                val url = CloudOAuthPkce.buildAuthorizeUrl(
                    provider = SyncProvider.GOOGLE_DRIVE,
                    clientId = clientId,
                    codeChallenge = challenge
                )
                CloudOAuthDialogFragment.newInstance(SyncProvider.GOOGLE_DRIVE, url, verifier, clientId)
                    .show(childFragmentManager, "oauth_dialog")
            }
            addIntent != null -> {
                addAccountLauncher.launch(addIntent)
            }
            else -> {
                binding.llOauthConfig.visibility = View.VISIBLE
                showStatusMessage("No Google account service found on this phone. Add a Google OAuth Client ID below or sign into Google on the device.")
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
                        "enter your Azure App Registration Client ID under 'Configure OAuth Client ID' below.\n\n" +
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

    private fun executeGoogleDriveOperation(accountEmail: String) {
        val ctx = requireContext()
        setBusy(true, "Connecting to Google Drive ($accountEmail)...")
        viewLifecycleOwner.lifecycleScope.launch {
            val tokenResult = PhoneAccountDiscovery.acquireGoogleDriveToken(ctx, accountEmail)
            if (_binding == null) return@launch

            when (tokenResult) {
                is DeviceTokenResult.NeedsConsent -> {
                    pendingConsentEmail = accountEmail
                    setBusy(true, "Awaiting Google Drive permission...")
                    consentLauncher.launch(tokenResult.consentIntent)
                }
                is DeviceTokenResult.Unavailable -> {
                    setBusy(false)
                    if (tokenResult.isUnregisteredApp) {
                        binding.llOauthConfig.visibility = View.VISIBLE
                    }
                    showStatusMessage(
                        if (tokenResult.isUnregisteredApp) {
                            "Google Drive API OAuth client is not registered for this APK signing certificate yet. " +
                                "Register Android OAuth for '${ctx.packageName}' in Google Cloud Console or add a Client ID below."
                        } else {
                            tokenResult.reason
                        }
                    )
                }
                is DeviceTokenResult.Success -> {
                    performDirectDriveTransfer(tokenResult.accessToken, accountEmail)
                }
            }
        }
    }

    private fun executeOAuthCloudOperation(accountEmail: String) {
        val ctx = requireContext()
        setBusy(true, if (mode == Mode.RESTORE) "Downloading from ${provider.displayName}..." else "Uploading to ${provider.displayName}...")
        viewLifecycleOwner.lifecycleScope.launch {
            val session = CloudOAuthPkce.ensureFreshAccessToken(ctx, provider)
            if (_binding == null) return@launch
            if (session == null) {
                CloudOAuthPkce.clearSession(ctx, provider)
                setBusy(false)
                refreshUi()
                showStatusMessage("${provider.displayName} session expired — please sign in again.")
                return@launch
            }
            if (provider == SyncProvider.GOOGLE_DRIVE) {
                performDirectDriveTransfer(session.accessToken, session.accountEmail.ifBlank { accountEmail })
            } else {
                performDirectOneDriveTransfer(session.accessToken, session.accountEmail.ifBlank { accountEmail })
            }
        }
    }

    private suspend fun performDirectDriveTransfer(accessToken: String, accountEmail: String) {
        val ctx = context ?: return
        val outcome = runCatching {
            if (mode == Mode.RESTORE) {
                SyncBackupManager.restoreFromGoogleDrive(accessToken, repository)
            } else {
                SyncBackupManager.syncToGoogleDrive(ctx, repository, accessToken, accountEmail)
            }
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
