# Privacy Policy for BatteryTracker (`Battery Stats`)

**Effective Date:** December 16, 2026  
**Developer:** Vinay Kumar (`@vinaykrofficial`)  
**Repository:** https://github.com/vinaykrofficial/Battery-Stats  
**Contact:** kumar.vinay831@gmail.com

## 1. Overview
BatteryTracker (`com.batterytracker`) is an open-source Android utility that records charging sessions and battery telemetry locally on your device. We do not operate proprietary analytics servers, display advertisements, sell user data, or track users across apps.

## 2. Data Stored Locally on Your Device
With your permission and background tracking enabled, BatteryTracker stores the following data strictly in a local SQLite database (`Room`) on your device:
- Battery charge start/end timestamps, battery percentage before and after charging, and charger type (`AC`, `USB`, `Wireless`)
- Live charging telemetry samples recorded during charging sessions (battery percentage, charging current in `mA`, voltage in `mV`, wattage in `W`, temperature in `°C`, and detected charging protocol)

## 3. Optional Cloud & Local Backup Sync
Cloud sync features are completely optional and only execute when you explicitly tap **Sync** or **Restore** in **Settings**:
- **Google Drive Sync:** Uses the non-sensitive `https://www.googleapis.com/auth/drive.file` scope via Google Sign-In / Google Play Services solely to create, update, and read BatteryTracker's own backup file (`My Drive/BatteryTracker/BatteryStats_Backup.json`) in your Google Drive. BatteryTracker cannot view or access other files in your Google Drive.
- **Microsoft OneDrive Sync:** Uses Microsoft Graph (`Files.ReadWrite`, `User.Read`, `offline_access`) solely to upload and restore `BatteryTracker/BatteryStats_Backup.json` in your OneDrive and display your signed-in account email.
- **Local Phone Storage:** Saves backup JSON files directly into `Downloads/BatteryTracker` on your device.

## 4. App Updates
When you manually tap **Check for updates**, BatteryTracker queries GitHub Releases (`https://api.github.com/repos/vinaykrofficial/Battery-Stats/releases/latest`) to check if a newer APK version is available.

## 5. Data Deletion
You can permanently delete all local session history at any time via **Settings → Clear all history**, unlink cloud accounts via the **Unlink** button inside Settings Cloud Sync, or delete `BatteryStats_Backup.json` directly from your Google Drive or OneDrive.
