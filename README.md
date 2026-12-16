# Battery Stats (`BatteryTracker`)

A modern Android app that automatically tracks every battery recharge session — recording **start time**, **end time**, **battery percentage before & after**, **charge duration**, **live current (mA)**, **voltage (V)**, **wattage (W)**, and **detected charging technology** in a local calendar-backed database with a **0%–100% Current & Voltage curve** and **24-hour charging timeline**.

[![Download APK](https://img.shields.io/github/v/release/vinaykrofficial/Battery-Stats?label=Download%20APK&color=00A854&style=for-the-badge)](https://github.com/vinaykrofficial/Battery-Stats/releases/latest)
![Android Min SDK](https://img.shields.io/badge/Min%20SDK-26%20(Android%208.0)-blue?style=for-the-badge)
![Target SDK](https://img.shields.io/badge/Target%20SDK-34%20(Android%2014)-brightgreen?style=for-the-badge)

---

## Features

- **Live Charging Dashboard (Current, Voltage & Protocol)**:
  - Displays real-time **Charging Current (`mA` & avg `mA`)**, **Battery Voltage (`V` & `mV`)**, **Power (`W`)**, and **Temperature (`°C`)**.
  - Automatically detects and classifies the active charging mechanism (`Qualcomm Quick Charge 2.0 / 3.0 / 4+ / 5`, `SuperVOOC / Warp Charge`, `VOOC / Dash`, `Xiaomi HyperCharge`, `Samsung Super Fast Charging 1.0 / 2.0`, `Vivo FlashCharge`, `Motorola TurboPower`, `USB Power Delivery (PD / PPS)`, `Qi Wireless`, `USB BC 1.2`) using live battery telemetry, negotiated charging limits, and device hardware.
  - Identifies the **connected phone brand, model, chipset/SoC, and Android version**, and lists the **supported charging technologies** for the device with the currently active protocol highlighted.
- **0% – 100% Current & Voltage Graph (Synced with Calendar)**:
  - Records live `(battery %, current mA, voltage V, wattage W, protocol)` telemetry points throughout every charging session in Room (`ChargeTelemetryPoint`).
  - Dual-axis chart plotting **Current (`mA`)** and **Voltage (`V`)** across **0% → 100%**, synced directly with the **Charging Calendar** (browse by date or tap *"View 0–100% Current & Voltage Graph"* from any calendar day sheet, or filter by individual session).
- **Automatic Charge Detection**:
  - Detects `ACTION_POWER_CONNECTED` and `ACTION_POWER_DISCONNECTED` via `ChargingReceiver` and `ChargingService` (foreground service with live charging notification), plus `BootReceiver` recovery across reboots.
- **Home Dashboard & Calendar Charge Log**:
  - Live **Animated Battery View** inside Home that dynamically adapts to charging (liquid wave + rising bubbles + pulsing bolt) and discharging (amber/red level + downward flow chevron).
  - Tabular battery percentage readout (`tnum`), gradient progress bar, today's charge count & net `%` gained, and persistent **Today's Sessions** log on Home (delete remains available from Calendar Day Detail if needed).
  - Interactive monthly calendar (`kizitonwose/calendar`) with charged-day indicators, dynamic monthly totals, and day-detail bottom sheets.
- **First-Time Onboarding Walkthrough**:
  - 4-page animated onboarding flow introducing auto-tracking, Power telemetry, Visual timelines, and Cloud Sync/Themes (replayable anytime via **Settings → Replay App Intro**).
- **24-Hour Charging Timeline & Daily Count**:
  - **7 / 14 / 30 Days** bar chart and an interactive **24-Hour Charging Timeline** showing exact start time and duration for every session.
- **UI & Motion**:
  - Spring-eased card reveals, tactile press feedback, tabular numeral telemetry alignment (`tnum`), custom vector icon set, and 120Hz high-refresh-rate smoothness.
- **Cloud & Local Sync + Themes & In-App Updater**:
  - **Google Drive**, **Microsoft OneDrive**, and **Local Phone Storage** JSON backup sync with brand vector logos and **Restore from Backup (`.json`)**, plus **CSV export**.
  - **System Default**, **Light Mode**, **Dark Mode**, and **AMOLED Pure Black (`#000000`)** toggle.
  - **In-App Update Checker & Installer** (checks GitHub Releases, downloads the APK with live progress, and launches the Android installer directly inside the app).
  - Developer card (**Vinay Kumar / @vinaykrofficial**) and GitHub link.

---

## Screenshots

| Onboarding Intro | Home (Charging) | Home (Discharging) | Power Dashboard | Cloud & Local Sync |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/onboarding-intro.png" width="160" alt="Onboarding Intro"/> | <img src="docs/screenshots/home-light.png" width="160" alt="Home Charging"/> | <img src="docs/screenshots/home-discharging.png" width="160" alt="Home Discharging"/> | <img src="docs/screenshots/power-dashboard.png" width="160" alt="Charging Dashboard"/> | <img src="docs/screenshots/settings-sync.png" width="160" alt="Cloud & Local Sync"/> |

---

## Tech Stack

- **Language**: Kotlin
- **UI**: Material Design 3, ViewBinding, ViewPager2, Navigation Component, `SwipeRefreshLayout`, custom Canvas `AnimatedBatteryView`, `BatteryFlowAnimationView`, `OnboardingIllustrationView`, and `ChargingTimelineView`
- **Database**: Room (`SQLite`) with KSP + Kotlin Coroutines & Flow (`ChargeSession` + `ChargeTelemetryPoint`)
- **Charts & Calendar**: [MPAndroidChart](https://github.com/PhilJay/MPAndroidChart) (`v3.1.0`) & [kizitonwose/Calendar](https://github.com/kizitonwose/Calendar) (`2.5.0`)

---

## Installation

1. Download the latest `.apk` from the [**Releases**](https://github.com/vinaykrofficial/Battery-Stats/releases/latest) page.
2. Open the APK on your Android 8.0+ device and allow installation from your browser/file manager.
3. Grant **Notifications** permission (Android 13+) for live charging status alerts, and optionally set **Settings → Background battery access** to *Unrestricted* on OEM skins that aggressively kill background services.
4. Future updates can be downloaded and installed directly inside the app via **Settings → Check for updates**.

---

## Building from Source

1. Clone the repository:
   ```bash
   git clone https://github.com/vinaykrofficial/Battery-Stats.git
   ```
2. Open the folder in **Android Studio** (JDK 17, Android SDK 34).
3. Sync Gradle and run on a device/emulator (`./gradlew testDebugUnitTest assembleDebug`).
