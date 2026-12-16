package com.batterytracker.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.batterytracker.BuildConfig
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.FragmentSettingsBinding
import com.batterytracker.service.ChargingService
import com.batterytracker.sync.SyncBackupManager
import com.batterytracker.sync.SyncProvider
import com.batterytracker.ui.onboarding.OnboardingActivity
import com.batterytracker.update.AppUpdateManager
import com.batterytracker.update.UpdateCheckResult
import com.batterytracker.update.UpdateUiController
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeBaseMode
import com.batterytracker.utils.ThemeManager
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var repository: ChargeRepository
    private lateinit var updateController: UpdateUiController
    private var suppressListeners = false
    private var isCheckingUpdates = false
    private var pendingSyncProvider: SyncProvider? = null

    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateController.onInstallPermissionResult()
    }

    private val createBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val provider = pendingSyncProvider
        pendingSyncProvider = null
        if (uri != null && provider != null && isAdded) {
            SyncBackupManager.saveLinkedUri(requireContext(), provider, uri)
            performSyncToUri(provider, uri)
        }
    }

    private val restoreBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && isAdded) {
            performRestoreFromUri(uri)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val db = ChargeDatabase.getInstance(requireContext())
        repository = ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao())

        updateController = UpdateUiController(
            context = requireContext(),
            lifecycleScope = viewLifecycleOwner.lifecycleScope,
            installPermissionLauncher = installPermissionLauncher,
            onStatusMessage = { msg ->
                _binding?.let {
                    Snackbar.make(it.root, msg, Snackbar.LENGTH_SHORT).show()
                }
            }
        )

        bindThemeControls()
        bindTrackingControls()
        bindSyncControls()
        bindDataControls()
        bindAboutAndUpdatesControls()
        refreshPermissionStatuses()
        refreshSyncStatuses()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatuses()
        refreshSyncStatuses()
    }

    private fun bindThemeControls() {
        val currentMode = ThemeManager.getThemeBaseMode(requireContext())
        val isAmoled = ThemeManager.isAmoledEnabled(requireContext())

        updateThemeCardHighlights(currentMode)

        suppressListeners = true
        binding.switchAmoled.isChecked = isAmoled
        suppressListeners = false

        binding.cardThemeSystem.setOnClickListener { selectBaseMode(ThemeBaseMode.SYSTEM) }
        binding.cardThemeLight.setOnClickListener { selectBaseMode(ThemeBaseMode.LIGHT) }
        binding.cardThemeDark.setOnClickListener { selectBaseMode(ThemeBaseMode.DARK) }

        binding.switchAmoled.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            val ctx = requireContext()
            ThemeManager.setAmoledEnabled(ctx, isChecked)
            if (isChecked && ThemeManager.getThemeBaseMode(ctx) == ThemeBaseMode.LIGHT) {
                ThemeManager.setThemeBaseMode(ctx, ThemeBaseMode.DARK)
            }
            requireActivity().recreate()
        }
    }

    private fun selectBaseMode(mode: ThemeBaseMode) {
        val ctx = requireContext()
        val previous = ThemeManager.getThemeBaseMode(ctx)
        if (previous == mode) return
        ThemeManager.setThemeBaseMode(ctx, mode)
        updateThemeCardHighlights(mode)
        requireActivity().recreate()
    }

    private fun updateThemeCardHighlights(selected: ThemeBaseMode) {
        val ctx = requireContext()
        val activeStroke = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val inactiveStroke = ThemeManager.resolveColor(ctx, R.attr.btStrokeSubtle)
        val activeBg = ThemeManager.resolveColor(ctx, R.attr.btAccentGreenContainer)
        val inactiveBg = ThemeManager.resolveColor(ctx, R.attr.btBgCardSubtle)

        val cards = listOf(
            ThemeBaseMode.SYSTEM to binding.cardThemeSystem,
            ThemeBaseMode.LIGHT to binding.cardThemeLight,
            ThemeBaseMode.DARK to binding.cardThemeDark
        )
        cards.forEach { (mode, card: MaterialCardView) ->
            if (mode == selected) {
                card.strokeColor = activeStroke
                card.setCardBackgroundColor(activeBg)
            } else {
                card.strokeColor = inactiveStroke
                card.setCardBackgroundColor(inactiveBg)
            }
        }
    }

    private fun bindTrackingControls() {
        suppressListeners = true
        binding.switchAutoTrack.isChecked = ThemeManager.isAutoTrackEnabled(requireContext())
        suppressListeners = false

        binding.switchAutoTrack.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            val ctx = requireContext()
            ThemeManager.setAutoTrackEnabled(ctx, isChecked)
            if (isChecked && BatteryUtils.isCharging(ctx)) {
                ChargingService.start(ctx, forceNew = false)
            }
        }

        binding.rowNotificationPerm.setOnClickListener {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
            }
            startActivity(intent)
        }

        binding.rowBatteryOpt.setOnClickListener {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            startActivity(intent)
        }
    }

    private fun refreshPermissionStatuses() {
        val ctx = requireContext()
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        binding.tvNotificationStatus.text = if (notifGranted) {
            "Enabled • Live charging alerts active"
        } else {
            "Disabled • Tap to enable in system settings"
        }

        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val unrestricted = pm.isIgnoringBatteryOptimizations(ctx.packageName)
        binding.tvBatteryOptStatus.text = if (unrestricted) {
            "Unrestricted • Background service protected"
        } else {
            "Optimized • Tap to allow unrestricted background access"
        }
    }

    private fun bindSyncControls() {
        MotionUtils.applyTactilePress(binding.btnSyncGdrive)
        MotionUtils.applyTactilePress(binding.btnSyncOnedrive)
        MotionUtils.applyTactilePress(binding.btnSyncLocal)
        MotionUtils.applyTactilePress(binding.rowRestoreBackup)

        binding.btnSyncGdrive.setOnClickListener {
            triggerProviderSync(SyncProvider.GOOGLE_DRIVE)
        }
        binding.btnSyncGdrive.setOnLongClickListener {
            promptRelinkProvider(SyncProvider.GOOGLE_DRIVE)
            true
        }

        binding.btnSyncOnedrive.setOnClickListener {
            triggerProviderSync(SyncProvider.ONEDRIVE)
        }
        binding.btnSyncOnedrive.setOnLongClickListener {
            promptRelinkProvider(SyncProvider.ONEDRIVE)
            true
        }

        binding.btnSyncLocal.setOnClickListener {
            triggerProviderSync(SyncProvider.LOCAL)
        }
        binding.btnSyncLocal.setOnLongClickListener {
            promptRelinkProvider(SyncProvider.LOCAL)
            true
        }

        binding.rowRestoreBackup.setOnClickListener {
            restoreBackupLauncher.launch(arrayOf("application/json", "*/*"))
        }
    }

    private fun triggerProviderSync(provider: SyncProvider) {
        val ctx = requireContext()
        val linkedUri = SyncBackupManager.getLinkedUri(ctx, provider)
        if (linkedUri != null) {
            performSyncToUri(provider, linkedUri)
            return
        }
        pendingSyncProvider = provider
        if (provider != SyncProvider.LOCAL && !SyncBackupManager.isProviderAppInstalled(ctx, provider)) {
            _binding?.let {
                Snackbar.make(
                    it.root,
                    "${provider.displayName} app not detected — choose any available account or folder",
                    Snackbar.LENGTH_SHORT
                ).show()
            }
        }
        createBackupLauncher.launch(SyncBackupManager.defaultBackupFilename())
    }

    private fun promptRelinkProvider(provider: SyncProvider) {
        val ctx = requireContext()
        if (SyncBackupManager.getLinkedUri(ctx, provider) == null) {
            triggerProviderSync(provider)
            return
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("${provider.displayName} Backup")
            .setMessage("Change the linked backup file location for ${provider.displayName}, or unlink it?")
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Unlink") { _, _ ->
                SyncBackupManager.clearLinkedUri(ctx, provider)
                refreshSyncStatuses()
                _binding?.let {
                    Snackbar.make(it.root, "${provider.displayName} unlinked", Snackbar.LENGTH_SHORT).show()
                }
            }
            .setPositiveButton("Choose New File") { _, _ ->
                pendingSyncProvider = provider
                createBackupLauncher.launch(SyncBackupManager.defaultBackupFilename())
            }
            .show()
    }

    private fun performSyncToUri(provider: SyncProvider, uri: Uri) {
        val ctx = requireContext()
        setSyncButtonEnabled(provider, false)
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = runCatching {
                SyncBackupManager.syncToUri(ctx, provider, uri, repository)
            }
            if (_binding == null) return@launch
            setSyncButtonEnabled(provider, true)
            outcome.onSuccess { result ->
                refreshSyncStatuses()
                Snackbar.make(
                    binding.root,
                    "Synced ${result.sessionCount} sessions to ${provider.displayName}",
                    Snackbar.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                // Stale or revoked SAF permission — reset so next tap prompts picker cleanly
                SyncBackupManager.clearLinkedUri(ctx, provider)
                refreshSyncStatuses()
                Snackbar.make(
                    binding.root,
                    "Sync failed (${err.localizedMessage ?: "re-pick destination"}): tap Sync to re-link",
                    Snackbar.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun performRestoreFromUri(uri: Uri) {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = runCatching {
                SyncBackupManager.restoreFromUri(ctx, uri, repository)
            }
            if (_binding == null) return@launch
            outcome.onSuccess { result ->
                Snackbar.make(
                    binding.root,
                    "Restored ${result.sessionCount} sessions (+${result.telemetryCount} samples)",
                    Snackbar.LENGTH_LONG
                ).show()
            }.onFailure { err ->
                Snackbar.make(
                    binding.root,
                    "Restore failed: ${err.localizedMessage ?: "invalid backup file"}",
                    Snackbar.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun setSyncButtonEnabled(provider: SyncProvider, enabled: Boolean) {
        val b = _binding ?: return
        when (provider) {
            SyncProvider.GOOGLE_DRIVE -> b.btnSyncGdrive.isEnabled = enabled
            SyncProvider.ONEDRIVE -> b.btnSyncOnedrive.isEnabled = enabled
            SyncProvider.LOCAL -> b.btnSyncLocal.isEnabled = enabled
        }
    }

    private fun refreshSyncStatuses() {
        val b = _binding ?: return
        val ctx = context ?: return

        b.tvSyncGdriveStatus.text = buildProviderStatusText(
            ctx,
            SyncProvider.GOOGLE_DRIVE,
            defaultHint = "Google Account backup"
        )
        b.tvSyncOnedriveStatus.text = buildProviderStatusText(
            ctx,
            SyncProvider.ONEDRIVE,
            defaultHint = "Microsoft cloud backup"
        )
        b.tvSyncLocalStatus.text = buildProviderStatusText(
            ctx,
            SyncProvider.LOCAL,
            defaultHint = "Save JSON to Downloads or device"
        )
    }

    private fun buildProviderStatusText(
        context: Context,
        provider: SyncProvider,
        defaultHint: String
    ): String {
        val linked = SyncBackupManager.getLinkedUri(context, provider) != null
        val lastSync = SyncBackupManager.getLastSyncTime(context, provider)
        val formattedTime = SyncBackupManager.formatLastSync(lastSync)
        return when {
            lastSync > 0L && linked -> "Linked • Synced $formattedTime"
            linked -> "Linked • Tap Sync to update"
            else -> "$defaultHint • Not synced yet"
        }
    }

    private fun bindDataControls() {
        binding.rowExportCsv.setOnClickListener {
            exportSessionsCsv()
        }

        binding.rowClearHistory.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear all history?")
                .setMessage("This will permanently delete all recorded charging sessions from the database.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete All") { _, _ ->
                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        repository.deleteAll()
                        withContext(Dispatchers.Main) {
                            _binding?.let {
                                Snackbar.make(it.root, "All charging sessions cleared", Snackbar.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                .show()
        }
    }

    private fun bindAboutAndUpdatesControls() {
        val versionName = BuildConfig.VERSION_NAME
        binding.tvDeveloperVersion.text =
            "${getString(R.string.developer_handle)} • BatteryTracker v$versionName"
        binding.tvUpdateStatus.text = "Current version: v$versionName • Tap to check"

        binding.rowCheckUpdates.setOnClickListener {
            if (isCheckingUpdates) return@setOnClickListener
            isCheckingUpdates = true
            binding.progressCheckUpdates.visibility = View.VISIBLE
            binding.ivCheckUpdatesChevron.visibility = View.GONE
            binding.tvUpdateStatus.text = "Checking GitHub Releases..."

            viewLifecycleOwner.lifecycleScope.launch {
                val result = AppUpdateManager.checkForUpdate(versionName)
                if (_binding == null) return@launch
                isCheckingUpdates = false
                binding.progressCheckUpdates.visibility = View.GONE
                binding.ivCheckUpdatesChevron.visibility = View.VISIBLE

                when (result) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        binding.tvUpdateStatus.text =
                            "Update available: v${result.release.versionName} • Tap to install"
                        updateController.showUpdateAvailableDialog(result.release)
                    }
                    is UpdateCheckResult.UpToDate -> {
                        binding.tvUpdateStatus.text = "Up to date (v${result.currentVersion})"
                        Snackbar.make(
                            binding.root,
                            "You are on the latest version (v${result.currentVersion})",
                            Snackbar.LENGTH_SHORT
                        ).show()
                    }
                    is UpdateCheckResult.Error -> {
                        binding.tvUpdateStatus.text = "Current version: v$versionName • Tap to retry"
                        Snackbar.make(binding.root, result.message, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
        }

        binding.rowGithubLink.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.github_repo_url)))
            startActivity(intent)
        }

        binding.rowReplayIntro.setOnClickListener {
            startActivity(
                Intent(requireContext(), OnboardingActivity::class.java)
                    .putExtra(OnboardingActivity.EXTRA_REPLAY, true)
            )
        }
    }

    private fun exportSessionsCsv() {
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val sessions = repository.getAllSessionsOnce()
            if (sessions.isEmpty()) {
                withContext(Dispatchers.Main) {
                    _binding?.let {
                        Snackbar.make(it.root, "No sessions to export yet", Snackbar.LENGTH_SHORT).show()
                    }
                }
                return@launch
            }

            val csv = buildString {
                appendLine("id,date,start_time,end_time,start_percent,end_percent,gained_percent,duration,charge_type")
                sessions.forEach { s ->
                    val start = BatteryUtils.formatTime(s.startTime)
                    val end = s.endTime?.let { BatteryUtils.formatTime(it) } ?: "Active"
                    val endPct = s.endPercent?.toString() ?: ""
                    val gain = s.endPercent?.let { (it - s.startPercent).toString() } ?: ""
                    val duration = BatteryUtils.formatDuration(s.startTime, s.endTime ?: System.currentTimeMillis())
                    appendLine("${s.id},${s.date},$start,$end,${s.startPercent},$endPct,$gain,$duration,${s.chargeType}")
                }
            }

            val exportDir = File(requireContext().cacheDir, "exports").apply { mkdirs() }
            val file = File(exportDir, "battery_tracker_sessions.csv")
            file.writeText(csv)

            val uri: Uri = FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.fileprovider",
                file
            )

            withContext(Dispatchers.Main) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, "Export Battery History"))
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
