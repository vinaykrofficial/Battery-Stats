package com.batterytracker.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.IdRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.NavigationUI
import androidx.navigation.ui.setupWithNavController
import com.batterytracker.BuildConfig
import com.batterytracker.R
import com.batterytracker.data.repository.BatterySessionReconciler
import com.batterytracker.databinding.ActivityMainBinding
import com.batterytracker.service.ChargingService
import com.batterytracker.service.ChargingWatchdogJobService
import com.batterytracker.ui.onboarding.OnboardingActivity
import com.batterytracker.update.AppUpdateManager
import com.batterytracker.update.UpdateCheckResult
import com.batterytracker.update.UpdateUiController
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController
    private lateinit var updateController: UpdateUiController

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result handled gracefully */ }

    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateController.onInstallPermissionResult()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyActivityTheme(this)
        super.onCreate(savedInstanceState)

        if (!ThemeManager.hasCompletedOnboarding(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        enableHighRefreshRate()

        if (intent.getBooleanExtra(EXTRA_FROM_SPLASH, false) && !MotionUtils.isReducedMotionEnabled(this)) {
            binding.root.alpha = 0f
            binding.root.scaleX = 0.96f
            binding.root.scaleY = 0.96f
            binding.root.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(MotionUtils.EASE_OUT_EXPO)
                .start()
        }

        updateController = UpdateUiController(
            context = this,
            lifecycleScope = lifecycleScope,
            installPermissionLauncher = installPermissionLauncher
        )

        val navHostFragment = supportFragmentManager
            .findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        navController = navHostFragment.navController

        setupBottomNavigation()
        requestNotificationPermission()
        syncActiveChargingIfNeeded()
        checkForUpdatesOnLaunchOnce()
    }

    private fun setupBottomNavigation() {
        binding.bottomNavigation.setupWithNavController(navController)

        binding.bottomNavigation.setOnItemSelectedListener { item ->
            val currentId = navController.currentDestination?.id
            if (item.itemId == R.id.homeFragment) {
                // Always return cleanly to the root Home destination
                val popped = navController.popBackStack(R.id.homeFragment, false)
                if (!popped && navController.currentDestination?.id != R.id.homeFragment) {
                    val options = NavOptions.Builder()
                        .setLaunchSingleTop(true)
                        .setPopUpTo(navController.graph.startDestinationId, inclusive = true)
                        .build()
                    navController.navigate(R.id.homeFragment, null, options)
                }
                true
            } else if (currentId == item.itemId) {
                true
            } else {
                val handled = NavigationUI.onNavDestinationSelected(item, navController)
                if (!handled || navController.currentDestination?.id != item.itemId) {
                    val options = NavOptions.Builder()
                        .setLaunchSingleTop(true)
                        .setPopUpTo(R.id.homeFragment, inclusive = false, saveState = false)
                        .build()
                    navController.navigate(item.itemId, null, options)
                }
                true
            }
        }

        binding.bottomNavigation.setOnItemReselectedListener { item ->
            navController.popBackStack(item.itemId, false)
        }
    }

    fun navigateToTab(@IdRes destinationId: Int) {
        if (!::navController.isInitialized) return
        if (binding.bottomNavigation.selectedItemId != destinationId) {
            binding.bottomNavigation.selectedItemId = destinationId
        } else {
            navController.popBackStack(destinationId, false)
        }
    }

    private fun enableHighRefreshRate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val currentDisplay: Display = display ?: return
            val activeMode = currentDisplay.mode ?: return
            val highestMode = currentDisplay.supportedModes
                .filter {
                    it.physicalWidth == activeMode.physicalWidth &&
                        it.physicalHeight == activeMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
            if (highestMode != null && highestMode.modeId != activeMode.modeId) {
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = highestMode.modeId
                }
            }
        }
    }

    private fun checkForUpdatesOnLaunchOnce() {
        if (hasCheckedUpdatesThisSession) return
        hasCheckedUpdatesThisSession = true
        lifecycleScope.launch {
            val result = AppUpdateManager.checkForUpdate(BuildConfig.VERSION_NAME)
            if (result is UpdateCheckResult.UpdateAvailable && !isFinishing && !isDestroyed) {
                updateController.showUpdateAvailableDialog(result.release)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (ThemeManager.hasCompletedOnboarding(this)) {
            syncActiveChargingIfNeeded()
        }
    }

    private fun syncActiveChargingIfNeeded() {
        if (!ThemeManager.isAutoTrackEnabled(this)) return
        ChargingWatchdogJobService.schedule(this)
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            BatterySessionReconciler.sanitizeCorruptedSessions(applicationContext)
            BatterySessionReconciler.reconcileCurrentPowerState(applicationContext)
        }
        ChargingService.startMonitorSafely(this, forceNewCharge = false)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        const val EXTRA_FROM_SPLASH = "extra_from_splash"
        private var hasCheckedUpdatesThisSession = false
    }
}
