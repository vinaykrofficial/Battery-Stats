# Production Release Signing Guide

BatteryTracker (`com.batterytracker`) uses a permanent PKCS12 release keystore stored **outside** this Git repository so private keys and passwords are never committed to source control.

## Certificate Metadata

- **Keystore Type:** `PKCS12` (`.jks`)
- **Key Algorithm:** `RSA 2048-bit` (`SHA256withRSA`)
- **Validity:** `10,000 days` (until `2054-05-18`)
- **Key Alias:** `batterytracker`
- **Distinguished Name (DN):** `CN=BatteryTracker, OU=Mobile, O=VinayKrOfficial, L=India, C=IN`
- **SHA-1 Fingerprint:** `11:76:C7:1D:7E:C1:44:0F:7B:4F:F3:BE:F7:62:E2:A6:43:42:07:DD`
- **SHA-256 Fingerprint:** `2E:BF:1C:9F:F0:DA:41:82:5F:A3:C9:55:63:EB:0A:52:9A:09:73:F7:F0:5A:35:8E:80:D6:0D:26:9D:DC:70:F2`

> Keep this certificate consistent across every future production release. Replacing the keystore breaks seamless in-app APK upgrades (`AppUpdateManager`) for existing installs and changes the SHA-1 fingerprint used for OAuth registrations.

## Storage & Backup Locations (Outside Repository)

- **Primary Keystore:** `C:\Users\Vinay\.android-signing\batterytracker-release.jks`
- **Local Backup Copy:** `C:\Users\Vinay\.android-signing-backup\batterytracker-release.jks`
- **Credentials Record:** `C:\Users\Vinay\.android-signing-backup\signing-credentials.txt`

### Backup Procedure

1. Store an encrypted offline/cloud backup of `batterytracker-release.jks` and `signing-credentials.txt` (e.g., password manager or encrypted archive) outside the working machine.
2. Never place `.jks`, `.keystore`, `.p12`, or plaintext credential files inside the repository folder.
3. Verify backup integrity at any time by comparing SHA-256 checksums:
   ```powershell
   Get-FileHash C:\Users\Vinay\.android-signing\batterytracker-release.jks, C:\Users\Vinay\.android-signing-backup\batterytracker-release.jks -Algorithm SHA256
   ```

## Environment Variables (Local & CI)

`app/build.gradle.kts` reads release signing settings from environment variables:

| Variable | Purpose |
| :--- | :--- |
| `ANDROID_KEYSTORE_PATH` | Path to `batterytracker-release.jks` |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias (`batterytracker`) |
| `KEY_PASSWORD` | Key entry password |

## GitHub Actions Secrets (`main-android.yml`)

The production workflow `.github/workflows/main-android.yml` builds `assembleRelease`, verifies the output with `apksigner`, and requires these repository secrets:

- `ANDROID_KEYSTORE_BASE64` (Base64-encoded contents of `batterytracker-release.jks`)
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

To regenerate `ANDROID_KEYSTORE_BASE64` from the backed-up keystore on Windows PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\Users\Vinay\.android-signing\batterytracker-release.jks"))
```

## Release Channels & Built-in Updater (`AppUpdateManager`)

`AppUpdateManager` checks `https://api.github.com/repos/vinaykrofficial/Battery-Stats/releases/latest` (and `/releases/latest` web fallback), which **only returns non-prerelease releases**.

- **`main-latest` (`--prerelease`):** Published automatically on pushes to `main` using the production keystore for internal testing. Not surfaced by the built-in updater.
- **Versioned Stable Releases (e.g. `v1.6.3`, non-prerelease):** Triggered by pushing a `v*` tag (or running `workflow_dispatch` with `release_tag`). The workflow verifies:
  1. `versionName` in `app/build.gradle.kts` matches the tag without `v` (e.g. `1.6.3`).
  2. `versionCode` is greater than `22`.
  3. The APK is signed with the same permanent production keystore and verified by `apksigner`.
  4. The asset is published as `BatteryTracker-<tag>.apk` on a non-prerelease `--latest` GitHub Release so `AppUpdateManager` discovers and installs it.

## Upgrade Migration for Existing Users

- **Old debug-signed APK (`v1.6.2` or earlier):** Android rejects in-place upgrades when the signing certificate changes (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Existing users must **uninstall the old debug-signed APK once** and install the new production-signed APK cleanly.
- **New production-signed APK:** Once installed, all future stable production releases signed with this same permanent keystore will download and upgrade normally in place via `AppUpdateManager`.

## Verifying a Signed Release APK

```bash
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
```
