package com.batterytracker.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.LayoutInflater
import androidx.activity.result.ActivityResultLauncher
import androidx.lifecycle.LifecycleCoroutineScope
import com.batterytracker.databinding.DialogUpdateAvailableBinding
import com.batterytracker.databinding.DialogUpdateProgressBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

class UpdateUiController(
    private val context: Context,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val installPermissionLauncher: ActivityResultLauncher<Intent>,
    private val onStatusMessage: (String) -> Unit = {}
) {

    private var pendingInstallApk: File? = null

    fun onInstallPermissionResult() {
        val apk = pendingInstallApk ?: return
        pendingInstallApk = null
        if (context.packageManager.canRequestPackageInstalls()) {
            launchPackageInstaller(apk)
        } else {
            onStatusMessage("Install permission is required to upgrade in-app")
        }
    }

    fun showUpdateAvailableDialog(release: ReleaseInfo) {
        val sizeStr = if (release.apkSizeBytes > 0L) {
            " • ${AppUpdateManager.formatBytesMb(release.apkSizeBytes)}"
        } else ""
        val indentPx = (16 * context.resources.displayMetrics.density).toInt()
        val formattedNotes = ReleaseNotesFormatter.formatToSpannable(
            release.releaseNotes,
            bulletIndentPx = indentPx
        )

        val dialogBinding = DialogUpdateAvailableBinding.inflate(LayoutInflater.from(context))
        dialogBinding.tvReleaseBadge.text = "v${release.versionName}"
        dialogBinding.tvReleaseApkMeta.text = "${release.apkName}$sizeStr"
        dialogBinding.tvReleaseNotes.text = formattedNotes

        MaterialAlertDialogBuilder(context)
            .setTitle("Update Available")
            .setView(dialogBinding.root)
            .setNegativeButton("Later", null)
            .setPositiveButton("Download & Upgrade") { _, _ ->
                startInAppDownloadAndInstall(release)
            }
            .show()
    }

    private fun startInAppDownloadAndInstall(release: ReleaseInfo) {
        val dialogBinding = DialogUpdateProgressBinding.inflate(LayoutInflater.from(context))
        dialogBinding.tvDownloadTitle.text = "Downloading ${release.apkName}..."
        dialogBinding.progressDownload.isIndeterminate = true

        var downloadJob: Job? = null

        val progressDialog = MaterialAlertDialogBuilder(context)
            .setTitle("Updating to v${release.versionName}")
            .setView(dialogBinding.root)
            .setCancelable(false)
            .setNegativeButton("Cancel") { d, _ ->
                downloadJob?.cancel()
                d.dismiss()
                onStatusMessage("Update download cancelled")
            }
            .create()

        progressDialog.show()

        downloadJob = lifecycleScope.launch {
            try {
                val apkFile = AppUpdateManager.downloadApk(context, release) { downloaded, total, pct ->
                    if (total > 0L) {
                        dialogBinding.progressDownload.isIndeterminate = false
                        dialogBinding.progressDownload.setProgressCompat(pct, true)
                        dialogBinding.tvDownloadBytes.text =
                            "${AppUpdateManager.formatBytesMb(downloaded)} / ${AppUpdateManager.formatBytesMb(total)} ($pct%)"
                    } else {
                        dialogBinding.progressDownload.isIndeterminate = true
                        dialogBinding.tvDownloadBytes.text =
                            "${AppUpdateManager.formatBytesMb(downloaded)} downloaded"
                    }
                }
                if (progressDialog.isShowing) {
                    progressDialog.dismiss()
                }
                installDownloadedApk(apkFile)
            } catch (_: CancellationException) {
                if (progressDialog.isShowing) progressDialog.dismiss()
            } catch (e: Exception) {
                if (progressDialog.isShowing) progressDialog.dismiss()
                MaterialAlertDialogBuilder(context)
                    .setTitle("Download Failed")
                    .setMessage(e.localizedMessage ?: "Could not download the update.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun installDownloadedApk(apkFile: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            pendingInstallApk = apkFile
            MaterialAlertDialogBuilder(context)
                .setTitle("Allow App Installs")
                .setMessage("To upgrade inside the app, allow BatteryTracker to install unknown apps. Once enabled, the update will resume automatically.")
                .setNegativeButton("Cancel") { _, _ ->
                    pendingInstallApk = null
                }
                .setPositiveButton("Allow") { _, _ ->
                    val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    installPermissionLauncher.launch(permIntent)
                }
                .show()
            return
        }
        launchPackageInstaller(apkFile)
    }

    private fun launchPackageInstaller(apkFile: File) {
        val intent = AppUpdateManager.buildInstallIntent(context, apkFile)
        context.startActivity(intent)
    }
}
