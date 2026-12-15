# Battery Stats (`BatteryTracker`)

A modern Android app that automatically tracks every battery recharge session — recording **start time**, **end time**, **battery percentage before & after**, **charge duration**, and **power source** (`AC`, `USB`, `Wireless`) in a local calendar-backed database with a **24-hour charging timeline**.

[![Download APK](https://img.shields.io/github/v/release/vinaykrofficial/Battery-Stats?label=Download%20APK&color=00A854&style=for-the-badge)](https://github.com/vinaykrofficial/Battery-Stats/releases/latest)
![Android Min SDK](https://img.shields.io/badge/Min%20SDK-26%20(Android%208.0)-blue?style=for-the-badge)
![Target SDK](https://img.shields.io/badge/Target%20SDK-34%20(Android%2014)-brightgreen?style=for-the-badge)

---

## Features

- **Automatic Charge Detection**: Detects `ACTION_POWER_CONNECTED` and `ACTION_POWER_DISCONNECTED` via `ChargingReceiver` and `ChargingService` (foreground service with live charging notification showing `%` gained and elapsed time), plus `BootReceiver` recovery across reboots.
- **Home Dashboard**:
  - Animated battery percentage readout and gradient progress bar.
  - Live charging status (`AC` / `USB` / `Wireless`), start time, `%` gained, and session duration.
  - Today's total recharge count, total `%` added, and total time on charger.
  - Swipe-to-delete session cards with instant **Undo**.
- **Calendar Charge Log**:
  - Interactive monthly calendar (`kizitonwose/calendar`) marking every day with recorded sessions.
  - Dynamic monthly summary (total charges, total `%` added, total charger time) as you browse months.
  - Tap any day to open a detailed bottom sheet listing every session for that date.
- **Analytics & 24-Hour Timeline**:
  - **7 / 14 / 30 Days** range filters.
  - **Daily Recharge Count** bar chart (`MPAndroidChart`).
  - **24-Hour Charging Timeline** (`ChargingTimelineView`) plotting every session by exact start hour (`00:00–24:00`) and duration — supporting multiple sessions per day, overnight sessions crossing midnight, and tap-to-inspect session details.
- **Themes & Settings**:
  - **System Default**, **Light Mode**, **Dark Mode**, and **AMOLED Pure Black (`#000000`)** toggle.
  - Auto-tracking toggle, notification permission status, and unrestricted background battery shortcut.
  - **Export entire history as CSV** via Android share sheet (`FileProvider`) and **Clear All History**.

---

## Screenshots

| Home (Light) | Home (AMOLED Black) | Calendar & Day Sheet | Analytics & 24h Timeline | Settings (AMOLED) |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home-light.png" width="180" alt="Home Light"/> | <img src="docs/screenshots/home-amoled.png" width="180" alt="Home AMOLED"/> | <img src="docs/screenshots/calendar-sheet.png" width="180" alt="Calendar Sheet"/> | <img src="docs/screenshots/analytics.png" width="180" alt="Analytics Timeline"/> | <img src="docs/screenshots/settings-amoled.png" width="180" alt="Settings AMOLED"/> |

---

## Tech Stack

- **Language**: Kotlin
- **UI**: Material Design 3, ViewBinding, Navigation Component, `SwipeRefreshLayout`, custom Canvas `ChargingTimelineView`
- **Database**: Room (`SQLite`) with KSP + Kotlin Coroutines & Flow
- **Charts & Calendar**: [MPAndroidChart](https://github.com/PhilJay/MPAndroidChart) (`v3.1.0`) & [kizitonwose/Calendar](https://github.com/kizitonwose/Calendar) (`2.5.0`)

---

## Installation

1. Download the latest `.apk` from the [**Releases**](https://github.com/vinaykrofficial/Battery-Stats/releases/latest) page.
2. Open the APK on your Android 8.0+ device and allow installation from your browser/file manager.
3. Grant **Notifications** permission (Android 13+) for live charging status alerts, and optionally set **Settings → Background battery access** to *Unrestricted* on OEM skins that aggressively kill background services.

---

## Building from Source

1. Clone the repository:
   ```bash
   git clone https://github.com/vinaykrofficial/Battery-Stats.git
   ```
2. Open the folder in **Android Studio** (JDK 17, Android SDK 34).
3. Sync Gradle and run on a device/emulator (`./gradlew testDebugUnitTest assembleDebug`).
