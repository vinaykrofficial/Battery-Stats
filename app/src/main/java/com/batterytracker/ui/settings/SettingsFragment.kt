package com.batterytracker.ui.settings

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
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
import com.batterytracker.service.DynamicChargingOverlay
import com.batterytracker.sync.CloudOAuthPkce
import com.batterytracker.sync.CloudUnauthorizedException
import com.batterytracker.sync.DeviceTokenResult
import com.batterytracker.sync.PhoneAccountDiscovery
import com.batterytracker.sync.SyncBackupManager
import com.batterytracker.sync.SyncProvider
import com.batterytracker.sync.TokenRefreshResult
import com.batterytracker.ui.aod.ChargingAodActivity
import com.batterytracker.ui.onboarding.OnboardingActivity
import com.batterytracker.update.AppUpdateManager
import com.batterytracker.update.UpdateCheckResult
import com.batterytracker.update.UpdateUiController
import com.batterytracker.utils.AodSolutionMode
import com.batterytracker.utils.BatteryMonitorPrefs
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeBaseMode
import com.batterytracker.utils.ThemeManager
import com.batterytracker.utils.UsageAndNetworkStatsHelper
import com.batterytracker.widget.BatteryWidgetCompactProvider
import com.batterytracker.widget.BatteryWidgetStripProvider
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

    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateController.onInstallPermissionResult()
    }

    private val localSaveAsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null && isAdded) {
            SyncBackupManager.saveLinkedUri(requireContext(), SyncProvider.LOCAL, uri)
            performLocalUriBackup(uri)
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
        repository = ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao(), db.batteryUsageDao(), db)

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

        childFragmentManager.setFragmentResultListener(
            CloudSyncBottomSheet.RESULT_CLOUD_SYNC_UPDATED,
            viewLifecycleOwner
        ) { _, bundle ->
            refreshSyncStatuses()
            val msg = bundle.getString(CloudSyncBottomSheet.EXTRA_MESSAGE)
            if (!msg.isNullOrBlank()) {
                _binding?.let {
                    Snackbar.make(it.root, msg, Snackbar.LENGTH_LONG).show()
                }
            }
        }

        bindThemeControls()
        bindTrackingControls()
        bindAodAndWidgetControls()
        bindSyncControls()
        bindDataControls()
        bindAboutAndUpdatesControls()
        refreshPermissionStatuses()
        refreshSyncStatuses()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatuses()
        refreshOverlaySwitchState()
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
        val ctx = requireContext()
        suppressListeners = true
        binding.switchAutoTrack.isChecked = ThemeManager.isAutoTrackEnabled(ctx)
        binding.switchHideNotification.isChecked = BatteryMonitorPrefs.isHideNotification(ctx)
        binding.switchChargeAlert.isChecked = BatteryMonitorPrefs.isChargeAlertEnabled(ctx)
        val chargeThreshold = BatteryMonitorPrefs.getChargeAlertThreshold(ctx)
        binding.sliderChargeAlert.value = chargeThreshold.toFloat()
        binding.tvChargeAlertBadge.text = "${chargeThreshold}%"
        binding.tvChargeAlertDesc.text = "Ping when charging crosses ${chargeThreshold}% to reduce high-voltage wear."

        binding.switchTempAlert.isChecked = BatteryMonitorPrefs.isTempAlertEnabled(ctx)
        val tempThreshold = BatteryMonitorPrefs.getTempAlertThresholdC(ctx)
        binding.sliderTempAlert.value = tempThreshold.toFloat()
        binding.tvTempAlertBadge.text = "$tempThreshold °C"
        binding.tvTempAlertDesc.text = "Alert if cell temperature climbs to $tempThreshold °C."

        binding.switchCountCallsAuto.isChecked = BatteryMonitorPrefs.isCountCallsAndAuto(ctx)
        suppressListeners = false

        MotionUtils.applyTactilePress(binding.btnAllowUnrestricted)
        MotionUtils.applyTactilePress(binding.btnOpenAppBatterySettings)

        binding.switchAutoTrack.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            ThemeManager.setAutoTrackEnabled(ctx, isChecked)
            if (isChecked) {
                ChargingService.startMonitorSafely(ctx, forceNewCharge = false)
            } else {
                ChargingService.stopMonitor(ctx)
            }
        }

        binding.switchHideNotification.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            BatteryMonitorPrefs.setHideNotification(ctx, isChecked)
            ChargingService.refreshNotification(ctx)
        }

        binding.switchChargeAlert.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            BatteryMonitorPrefs.setChargeAlertEnabled(ctx, isChecked)
        }

        binding.sliderChargeAlert.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt()
            binding.tvChargeAlertBadge.text = "${pct}%"
            binding.tvChargeAlertDesc.text = "Ping when charging crosses ${pct}% to reduce high-voltage wear."
            if (fromUser) {
                BatteryMonitorPrefs.setChargeAlertThreshold(ctx, pct)
            }
        }

        binding.switchTempAlert.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            BatteryMonitorPrefs.setTempAlertEnabled(ctx, isChecked)
        }

        binding.sliderTempAlert.addOnChangeListener { _, value, fromUser ->
            val tempC = value.toInt()
            binding.tvTempAlertBadge.text = "$tempC °C"
            binding.tvTempAlertDesc.text = "Alert if cell temperature climbs to $tempC °C."
            if (fromUser) {
                BatteryMonitorPrefs.setTempAlertThresholdC(ctx, tempC)
            }
        }

        binding.switchCountCallsAuto.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            BatteryMonitorPrefs.setCountCallsAndAuto(ctx, isChecked)
        }

        binding.btnAllowUnrestricted.setOnClickListener {
            val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${ctx.packageName}")
            }
            val launched = runCatching { startActivity(direct) }.isSuccess
            if (!launched) {
                runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
        }

        binding.btnOpenAppBatterySettings.setOnClickListener {
            val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${ctx.packageName}")
            }
            runCatching { startActivity(details) }
        }

        binding.rowUsageAccess.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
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

    private fun bindAodAndWidgetControls() {
        val ctx = requireContext()

        MotionUtils.applyTactilePress(binding.chipAodLiveBadge)
        MotionUtils.applyTactilePress(binding.chipAodChargingDream)
        MotionUtils.applyTactilePress(binding.chipAodWidgets)
        MotionUtils.applyTactilePress(binding.btnTestDynamicIsland)
        MotionUtils.applyTactilePress(binding.btnLaunchChargingAod)
        MotionUtils.applyTactilePress(binding.btnOpenDreamSettings)
        MotionUtils.applyTactilePress(binding.btnPinCompactWidget)
        MotionUtils.applyTactilePress(binding.btnPinStripWidget)

        applyAodModeSelection(BatteryMonitorPrefs.getAodSolutionMode(ctx))
        binding.chipAodLiveBadge.setOnClickListener { selectAodMode(AodSolutionMode.LIVE_BADGE) }
        binding.chipAodChargingDream.setOnClickListener { selectAodMode(AodSolutionMode.CHARGING_DREAM) }
        binding.chipAodWidgets.setOnClickListener { selectAodMode(AodSolutionMode.AMOLED_WIDGETS) }

        suppressListeners = true
        binding.switchDynamicPercentIcon.isChecked = BatteryMonitorPrefs.isDynamicPercentIconEnabled(ctx)
        binding.switchPlugDynamicIsland.isChecked = BatteryMonitorPrefs.isPlugDynamicIslandEnabled(ctx)
        binding.switchOverlayCapsule.isChecked =
            BatteryMonitorPrefs.isOverlayCapsuleEnabled(ctx) && DynamicChargingOverlay.canDrawOverlays(ctx)
        binding.switchAutoLaunchAod.isChecked = BatteryMonitorPrefs.isAutoLaunchChargingAodEnabled(ctx)
        suppressListeners = false
        refreshOverlaySwitchState()

        binding.switchDynamicPercentIcon.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            BatteryMonitorPrefs.setDynamicPercentIconEnabled(ctx, isChecked)
            ChargingService.refreshNotification(ctx)
        }

        binding.switchPlugDynamicIsland.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            BatteryMonitorPrefs.setPlugDynamicIslandEnabled(ctx, isChecked)
        }

        binding.switchOverlayCapsule.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            if (isChecked && !DynamicChargingOverlay.canDrawOverlays(ctx)) {
                suppressListeners = true
                binding.switchOverlayCapsule.isChecked = false
                suppressListeners = false
                BatteryMonitorPrefs.setOverlayCapsuleEnabled(ctx, true)
                val overlayIntent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${ctx.packageName}")
                )
                val opened = runCatching { startActivity(overlayIntent) }.isSuccess
                if (!opened) {
                    _binding?.let {
                        Snackbar.make(it.root, "Enable Display Over Other Apps in system settings.", Snackbar.LENGTH_SHORT).show()
                    }
                }
            } else {
                BatteryMonitorPrefs.setOverlayCapsuleEnabled(ctx, isChecked)
            }
        }

        binding.btnTestDynamicIsland.setOnClickListener {
            ChargingService.triggerPlugTestPopup(ctx)
            _binding?.let {
                Snackbar.make(it.root, "Sent Dynamic plug-in notification preview", Snackbar.LENGTH_SHORT).show()
            }
        }

        binding.btnLaunchChargingAod.setOnClickListener {
            startActivity(Intent(ctx, ChargingAodActivity::class.java))
        }

        binding.switchAutoLaunchAod.setOnCheckedChangeListener { _, isChecked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            BatteryMonitorPrefs.setAutoLaunchChargingAodEnabled(ctx, isChecked)
            if (isChecked && !DynamicChargingOverlay.canDrawOverlays(ctx)) {
                val overlayIntent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${ctx.packageName}")
                )
                runCatching { startActivity(overlayIntent) }
            }
        }

        binding.btnOpenDreamSettings.setOnClickListener {
            val launched = runCatching {
                startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
            }.isSuccess
            if (!launched) {
                runCatching { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
            }
        }

        binding.btnPinCompactWidget.setOnClickListener {
            requestPinAppWidget(BatteryWidgetCompactProvider::class.java, "Battery Vitals (2×1)")
        }

        binding.btnPinStripWidget.setOnClickListener {
            requestPinAppWidget(BatteryWidgetStripProvider::class.java, "Battery Telemetry Strip (4×1)")
        }
    }

    private fun selectAodMode(mode: AodSolutionMode) {
        val ctx = requireContext()
        BatteryMonitorPrefs.setAodSolutionMode(ctx, mode)
        if (mode == AodSolutionMode.CHARGING_DREAM && !BatteryMonitorPrefs.isAutoLaunchChargingAodEnabled(ctx)) {
            BatteryMonitorPrefs.setAutoLaunchChargingAodEnabled(ctx, true)
            suppressListeners = true
            binding.switchAutoLaunchAod.isChecked = true
            suppressListeners = false
        }
        applyAodModeSelection(mode)
    }

    private fun applyAodModeSelection(mode: AodSolutionMode) {
        val ctx = requireContext()
        val green = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val secondary = ThemeManager.resolveColor(ctx, R.attr.btTextSecondary)

        listOf(
            AodSolutionMode.LIVE_BADGE to binding.chipAodLiveBadge,
            AodSolutionMode.CHARGING_DREAM to binding.chipAodChargingDream,
            AodSolutionMode.AMOLED_WIDGETS to binding.chipAodWidgets
        ).forEach { (key, chip) ->
            val active = key == mode
            chip.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)
            chip.setTextColor(if (active) green else secondary)
            chip.setTypeface(chip.typeface, if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }

        binding.llAodModeLiveBadge.visibility =
            if (mode == AodSolutionMode.LIVE_BADGE) View.VISIBLE else View.GONE
        binding.llAodModeChargingDream.visibility =
            if (mode == AodSolutionMode.CHARGING_DREAM) View.VISIBLE else View.GONE
        binding.llAodModeWidgets.visibility =
            if (mode == AodSolutionMode.AMOLED_WIDGETS) View.VISIBLE else View.GONE
    }

    private fun refreshOverlaySwitchState() {
        val b = _binding ?: return
        val ctx = context ?: return
        val granted = DynamicChargingOverlay.canDrawOverlays(ctx)
        val pref = BatteryMonitorPrefs.isOverlayCapsuleEnabled(ctx)
        suppressListeners = true
        b.switchOverlayCapsule.isChecked = pref && granted
        suppressListeners = false
        b.tvOverlayCapsuleDesc.text = if (granted) {
            "Overlay permission granted • Expands top camera capsule when plugged in."
        } else {
            "Animate a sleek black Dynamic Island pill near the top camera notch (grants overlay permission)."
        }
        b.tvAutoLaunchAodDesc.text = if (granted) {
            "Ready • Opens Charging AOD every time you connect a charger, even on lockscreen."
        } else {
            "Open Charging AOD on every plug-in (grant Display Over Other Apps for reliable lockscreen launch)."
        }
    }

    private fun requestPinAppWidget(providerClass: Class<*>, label: String) {
        val ctx = requireContext()
        val mgr = AppWidgetManager.getInstance(ctx)
        if (mgr.isRequestPinAppWidgetSupported) {
            val component = ComponentName(ctx, providerClass)
            val queued = runCatching { mgr.requestPinAppWidget(component, null, null) }.getOrDefault(false)
            if (queued) return
        }
        _binding?.let {
            Snackbar.make(
                it.root,
                "Long-press Home Screen or LockStar → Widgets → select $label",
                Snackbar.LENGTH_LONG
            ).show()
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
            "Enabled • Live monitor & alerts active"
        } else {
            "Disabled • Tap to enable in system settings"
        }

        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val unrestricted = pm.isIgnoringBatteryOptimizations(ctx.packageName)
        binding.llBatteryWarningBox.visibility = if (unrestricted) View.GONE else View.VISIBLE
        binding.tvBatteryOptStatus.text = if (unrestricted) {
            "Unrestricted • Background monitor protected"
        } else {
            "Optimized • Tap to allow unrestricted background access"
        }

        val usageGranted = UsageAndNetworkStatsHelper.hasUsageAccess(ctx)
        binding.tvUsageAccessStatus.text = if (usageGranted) {
            "Enabled • Exact screen-on time, Wi-Fi/Mobile & app drain active"
        } else {
            "Disabled • Tap to enable exact Android usage history"
        }
    }

    private fun bindSyncControls() {
        MotionUtils.applyTactilePress(binding.btnSyncGdrive)
        MotionUtils.applyTactilePress(binding.btnSyncOnedrive)
        MotionUtils.applyTactilePress(binding.btnSyncLocal)
        MotionUtils.applyTactilePress(binding.rowRestoreBackup)

        binding.btnSyncGdrive.setOnClickListener {
            triggerGoogleDriveDirectSync()
        }
        binding.btnSyncGdrive.setOnLongClickListener {
            openCloudSyncSheet(SyncProvider.GOOGLE_DRIVE, CloudSyncBottomSheet.Mode.SYNC)
            true
        }

        binding.btnSyncOnedrive.setOnClickListener {
            triggerOneDriveDirectSync()
        }
        binding.btnSyncOnedrive.setOnLongClickListener {
            openCloudSyncSheet(SyncProvider.ONEDRIVE, CloudSyncBottomSheet.Mode.SYNC)
            true
        }

        binding.btnSyncLocal.setOnClickListener {
            performDirectLocalBackup()
        }
        binding.btnSyncLocal.setOnLongClickListener {
            localSaveAsLauncher.launch(SyncBackupManager.defaultBackupFilename())
            true
        }

        binding.rowRestoreBackup.setOnClickListener {
            showRestoreSourceDialog()
        }
    }

    private fun triggerGoogleDriveDirectSync() {
        val ctx = requireContext()
        val oauthSession = CloudOAuthPkce.getSession(ctx, SyncProvider.GOOGLE_DRIVE)
        if (oauthSession != null) {
            setSyncButtonEnabled(SyncProvider.GOOGLE_DRIVE, false)
            viewLifecycleOwner.lifecycleScope.launch {
                when (val refreshRes = CloudOAuthPkce.ensureFreshSessionResult(ctx, SyncProvider.GOOGLE_DRIVE)) {
                    is TokenRefreshResult.Success -> {
                        val fresh = refreshRes.session
                        val res = runCatching {
                            SyncBackupManager.syncToGoogleDrive(ctx, repository, fresh.accessToken, fresh.accountEmail)
                        }
                        if (_binding == null) return@launch
                        setSyncButtonEnabled(SyncProvider.GOOGLE_DRIVE, true)
                        res.onSuccess { r ->
                            refreshSyncStatuses()
                            Snackbar.make(binding.root, "Synced ${r.sessionCount} sessions to Google Drive", Snackbar.LENGTH_SHORT).show()
                        }.onFailure {
                            openCloudSyncSheet(SyncProvider.GOOGLE_DRIVE, CloudSyncBottomSheet.Mode.SYNC)
                        }
                    }
                    is TokenRefreshResult.TransientError -> {
                        if (_binding == null) return@launch
                        setSyncButtonEnabled(SyncProvider.GOOGLE_DRIVE, true)
                        Snackbar.make(binding.root, refreshRes.reason, Snackbar.LENGTH_LONG).show()
                    }
                    is TokenRefreshResult.Revoked, TokenRefreshResult.MissingSession -> {
                        if (_binding == null) return@launch
                        setSyncButtonEnabled(SyncProvider.GOOGLE_DRIVE, true)
                        openCloudSyncSheet(SyncProvider.GOOGLE_DRIVE, CloudSyncBottomSheet.Mode.SYNC)
                    }
                }
            }
            return
        }

        val selectedAccount = PhoneAccountDiscovery.getSelectedAccount(ctx, SyncProvider.GOOGLE_DRIVE)
        if (selectedAccount == null) {
            // Inspect phone accounts / prompt sign-in inside the app (never File Manager)
            openCloudSyncSheet(SyncProvider.GOOGLE_DRIVE, CloudSyncBottomSheet.Mode.SYNC)
            return
        }

        setSyncButtonEnabled(SyncProvider.GOOGLE_DRIVE, false)
        viewLifecycleOwner.lifecycleScope.launch {
            val initialTokenResult = PhoneAccountDiscovery.acquireGoogleDriveToken(ctx, selectedAccount.name)
            if (_binding == null) return@launch
            if (initialTokenResult is DeviceTokenResult.Success) {
                var outcome = runCatching {
                    SyncBackupManager.syncToGoogleDrive(
                        ctx,
                        repository,
                        initialTokenResult.accessToken,
                        selectedAccount.name
                    )
                }
                if (outcome.exceptionOrNull() is CloudUnauthorizedException) {
                    PhoneAccountDiscovery.invalidateGoogleDriveToken(ctx, initialTokenResult.accessToken)
                    val retriedTokenResult = PhoneAccountDiscovery.acquireGoogleDriveToken(
                        ctx,
                        selectedAccount.name,
                        invalidateExistingToken = true
                    )
                    if (retriedTokenResult is DeviceTokenResult.Success) {
                        outcome = runCatching {
                            SyncBackupManager.syncToGoogleDrive(
                                ctx,
                                repository,
                                retriedTokenResult.accessToken,
                                selectedAccount.name
                            )
                        }
                    }
                }
                if (_binding == null) return@launch
                setSyncButtonEnabled(SyncProvider.GOOGLE_DRIVE, true)
                outcome.onSuccess { result ->
                    refreshSyncStatuses()
                    Snackbar.make(
                        binding.root,
                        "Synced ${result.sessionCount} sessions to Google Drive (${selectedAccount.name})",
                        Snackbar.LENGTH_LONG
                    ).show()
                }.onFailure {
                    openCloudSyncSheet(SyncProvider.GOOGLE_DRIVE, CloudSyncBottomSheet.Mode.SYNC)
                }
            } else {
                setSyncButtonEnabled(SyncProvider.GOOGLE_DRIVE, true)
                openCloudSyncSheet(SyncProvider.GOOGLE_DRIVE, CloudSyncBottomSheet.Mode.SYNC)
            }
        }
    }

    private fun triggerOneDriveDirectSync() {
        val ctx = requireContext()
        val oauthSession = CloudOAuthPkce.getSession(ctx, SyncProvider.ONEDRIVE)
        if (oauthSession == null) {
            openCloudSyncSheet(SyncProvider.ONEDRIVE, CloudSyncBottomSheet.Mode.SYNC)
            return
        }

        setSyncButtonEnabled(SyncProvider.ONEDRIVE, false)
        viewLifecycleOwner.lifecycleScope.launch {
            val fresh = CloudOAuthPkce.ensureFreshAccessToken(ctx, SyncProvider.ONEDRIVE)
            if (_binding == null) return@launch
            if (fresh == null) {
                setSyncButtonEnabled(SyncProvider.ONEDRIVE, true)
                openCloudSyncSheet(SyncProvider.ONEDRIVE, CloudSyncBottomSheet.Mode.SYNC)
                return@launch
            }
            val outcome = runCatching {
                SyncBackupManager.syncToOneDrive(ctx, repository, fresh.accessToken, fresh.accountEmail)
            }
            if (_binding == null) return@launch
            setSyncButtonEnabled(SyncProvider.ONEDRIVE, true)
            outcome.onSuccess { result ->
                refreshSyncStatuses()
                val label = fresh.accountEmail.ifBlank { "OneDrive" }
                Snackbar.make(
                    binding.root,
                    "Synced ${result.sessionCount} sessions to OneDrive ($label)",
                    Snackbar.LENGTH_LONG
                ).show()
            }.onFailure {
                openCloudSyncSheet(SyncProvider.ONEDRIVE, CloudSyncBottomSheet.Mode.SYNC)
            }
        }
    }

    private fun openCloudSyncSheet(provider: SyncProvider, mode: CloudSyncBottomSheet.Mode) {
        if (!isAdded) return
        val existing = childFragmentManager.findFragmentByTag(CloudSyncBottomSheet.TAG)
        if (existing != null) return
        CloudSyncBottomSheet.newInstance(provider, mode)
            .show(childFragmentManager, CloudSyncBottomSheet.TAG)
    }

    private fun showRestoreSourceDialog() {
        val options = arrayOf(
            "Restore from Google Drive",
            "Restore from OneDrive",
            "Choose local .json file on phone"
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Restore Charging Log")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openCloudSyncSheet(SyncProvider.GOOGLE_DRIVE, CloudSyncBottomSheet.Mode.RESTORE)
                    1 -> openCloudSyncSheet(SyncProvider.ONEDRIVE, CloudSyncBottomSheet.Mode.RESTORE)
                    else -> restoreBackupLauncher.launch(arrayOf("application/json", "*/*"))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun performDirectLocalBackup() {
        val ctx = requireContext()
        setSyncButtonEnabled(SyncProvider.LOCAL, false)
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = runCatching {
                SyncBackupManager.syncToLocalDownloads(ctx, repository)
            }
            if (_binding == null) return@launch
            setSyncButtonEnabled(SyncProvider.LOCAL, true)
            outcome.onSuccess { result ->
                refreshSyncStatuses()
                Snackbar.make(
                    binding.root,
                    "Saved ${result.sessionCount} sessions to ${result.remotePath}",
                    Snackbar.LENGTH_LONG
                ).show()
            }.onFailure { err ->
                Snackbar.make(
                    binding.root,
                    "Local save failed: ${err.localizedMessage ?: "storage unavailable"}",
                    Snackbar.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun performLocalUriBackup(uri: Uri) {
        val ctx = requireContext()
        setSyncButtonEnabled(SyncProvider.LOCAL, false)
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = runCatching {
                SyncBackupManager.syncToUri(ctx, SyncProvider.LOCAL, uri, repository)
            }
            if (_binding == null) return@launch
            setSyncButtonEnabled(SyncProvider.LOCAL, true)
            outcome.onSuccess { result ->
                refreshSyncStatuses()
                Snackbar.make(
                    binding.root,
                    "Saved ${result.sessionCount} sessions to chosen file",
                    Snackbar.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                Snackbar.make(
                    binding.root,
                    "Save failed: ${err.localizedMessage ?: "error"}",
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

        b.tvSyncGdriveStatus.text = buildCloudProviderStatusText(
            ctx,
            SyncProvider.GOOGLE_DRIVE,
            defaultHint = "Google Account cloud backup"
        )
        b.tvSyncOnedriveStatus.text = buildCloudProviderStatusText(
            ctx,
            SyncProvider.ONEDRIVE,
            defaultHint = "Microsoft OneDrive cloud backup"
        )
        val localLastSync = SyncBackupManager.getLastSyncTime(ctx, SyncProvider.LOCAL)
        b.tvSyncLocalStatus.text = if (localLastSync > 0L) {
            "${SyncBackupManager.formatLastSync(localLastSync)} • Downloads/BatteryTracker"
        } else {
            "Save directly to Downloads/BatteryTracker"
        }
    }

    private fun buildCloudProviderStatusText(
        context: Context,
        provider: SyncProvider,
        defaultHint: String
    ): String {
        val oauthEmail = CloudOAuthPkce.getSession(context, provider)?.accountEmail?.takeIf { it.isNotBlank() }
        val phoneAccount = PhoneAccountDiscovery.getSelectedAccount(context, provider)?.name
        val lastAccount = SyncBackupManager.getLastSyncAccount(context, provider).takeIf { it.isNotBlank() }
        val deviceAccounts = PhoneAccountDiscovery.getDeviceAccounts(context, provider)
        val lastSync = SyncBackupManager.getLastSyncTime(context, provider)
        val formattedTime = SyncBackupManager.formatLastSync(lastSync)

        val accountLabel = oauthEmail ?: phoneAccount ?: lastAccount
        return when {
            lastSync > 0L && accountLabel != null -> "$formattedTime • $accountLabel"
            lastSync > 0L -> formattedTime
            accountLabel != null -> "Account: $accountLabel • Ready to sync"
            deviceAccounts.isNotEmpty() -> "${deviceAccounts.size} account(s) on phone • Tap Sync"
            else -> "$defaultHint • Sign in to sync"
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
