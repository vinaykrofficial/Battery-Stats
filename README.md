# Battery Stats (`BatteryTracker`)

A modern Android app that tracks every battery charge and discharge cycle — combining **live power & protocol detection**, **0%–100% current/voltage curves**, **real battery health & charging care scoring**, **discharge & deep-sleep timelines**, and **per-app foreground drain** in a clean Material 3 interface backed by a local calendar database and private cloud sync.

[![Download APK](https://img.shields.io/github/v/release/vinaykrofficial/Battery-Stats?label=Download%20APK&color=00A854&style=for-the-badge)](https://github.com/vinaykrofficial/Battery-Stats/releases/latest)
![Android Min SDK](https://img.shields.io/badge/Min%20SDK-26%20(Android%208.0)-blue?style=for-the-badge)
![Target SDK](https://img.shields.io/badge/Target%20SDK-34%20(Android%2014)-brightgreen?style=for-the-badge)

---

## Features

- **Home & Cell Vitals Snapshot**:
  - Live **Animated Battery View** that adapts dynamically between charging (emerald-to-cobalt liquid wave, bubbles, and pulsing bolt) and discharging (amber/red level indicator with downward flow).
  - Compact **Cell Vitals** card showing capacity retention bar, hardware/tracked cycle count, **Health %**, **Care Index**, and **Active Screen On** time with one-tap navigation to Analytics.
  - Persistent **Today's Sessions** log and quick-glance recharge count & net `%` added counters.
- **Live Charging Dashboard (`Power`)**:
  - Real-time **Current (`mA` & avg `mA`)**, **Voltage (`V` & `mV`)**, **Power (`W`)**, and **Temperature (`°C`)**.
  - Automatic charging protocol recognition (`Qualcomm Quick Charge 2.0 / 3.0 / 4+ / 5`, `SuperVOOC / Warp`, `VOOC / Dash`, `Xiaomi HyperCharge`, `Samsung Super Fast Charging 1.0 / 2.0`, `Vivo FlashCharge`, `Motorola TurboPower`, `USB PD / PPS`, `Qi Wireless`, `USB BC 1.2`).
  - Displays connected device brand, model, chipset, Android version, and supported fast-charging standards.
- **Analytics — Vitals & Drain**:
  - **Discharge & Deep Sleep**: Interactive emerald-to-cobalt drain timeline with a **Screen Active** ribbon track, finger-scrub inspection (`Slide curve to inspect`), 3-up **Screen On / Idle / Deep Sleep** telemetry tiles, drain rates (`%/hr`), energy used (`mAh`), and projected full-charge SoT.
  - **Cell Health & Care**: Real battery health estimate (via Android `CHARGE_COUNTER` calibrated above 95% vs design capacity), **Care Index (`/100`)** based on thermal & overcharge habits, and interactive 7-day **Full-Charge Dwell (100%)** capsule chart with dashed average line.
  - **Connectivity & App Drain**: Wi-Fi vs Cellular data bytes and Screen On/Off split paired with **Top Foreground Drain** showing real app icons, active duration, proportional share bar, `%` share, and estimated `mAh`.
  - **Discharge & Endurance Log**: Unified tabbed view switching cleanly between **Recent Unplugs** and **100% Endurance** runs.
- **Analytics — Charge Curves & Calendar Sync**:
  - Dual-axis **0%–100% Current (`mA`) & Voltage (`V`)** curve synced directly with the monthly **Calendar**, plus per-session filter chips.
  - **Daily Recharge Count** (`7 / 14 / 30 Days`) interactive bar chart and **24-Hour Charging Timeline** showing start time and bounded duration for each session.
- **Reliable Background Monitor & Alerts**:
  - Foreground monitor + `BootReceiver` + `JobScheduler` watchdog + automatic startup orphan-session sanitization (`BatterySessionReconciler`) so missed unplug broadcasts never corrupt timelines.
  - Configurable **Charge Target Reminder** (default `80%`), **Thermal Safeguard Alert** (default `42 °C`), **Compact Status Notification**, and **Include Active Calls & Auto** Screen-On toggle.
- **Themes, Cloud Sync & In-App Updates**:
  - **System Default**, **Light**, **Dark**, and **AMOLED Pure Black (`#000000`)** themes using **Plus Jakarta Sans** (`tnum`).
  - Direct in-app JSON backup sync to **Google Drive**, **Microsoft OneDrive**, or **Local Phone Storage**, plus JSON restore and **CSV export**.
  - **In-App Update Checker & Installer** pulling releases directly from GitHub.

---

## Pros & Cons

### Pros
- **All Analytics Free & Unlocked**: Real battery health calibration, full 100% endurance runs, per-app foreground drain, network breakdown, deep sleep %, and custom alerts come unlocked out of the box with no Pro paywalls or ads.
- **Privacy-First Local Storage**: Telemetry stays in your device's encrypted app Room/SQLite database; optional cloud backups go directly to *your own* Google Drive or OneDrive account.
- **Hardware-True & Self-Healing Data**: Uses Android's `BatteryManager` charge counter (`CHARGE_COUNTER`), hardware cycle counts (`BATTERY_PROPERTY_CYCLE_COUNT` where exposed), `UsageStatsManager`, and automatic orphan-session sanitization (`v1.5.1+`) to prevent corrupted multi-day bars.
- **Smooth 120Hz Custom Canvas UI**: Pre-allocated `Paint`/`Path` hardware-accelerated charts with sub-300ms ease-out motion, tabular numerals (`tnum`), reduced-motion accessibility support, and AMOLED black mode.

### Cons / Limitations
- **OEM Background Restrictions**: On aggressive skins (ColorOS/OxygenOS, MIUI/HyperOS, OneUI, FunTouchOS), granting **Unrestricted** battery access in Settings is recommended so overnight charges and background screen-off samples aren't paused by the OS.
- **Permission Dependency for Usage Stats**: Per-app foreground drain icons/shares, Wi-Fi/Cellular byte totals, and exact OS Screen-On time require manually enabling Android **Usage Access**.
- **Health Calibration Accuracy Varies by Device**: Real capacity `%` requires at least one charge past 95% and depends on how accurately the device's kernel/HAL reports `BATTERY_PROPERTY_CHARGE_COUNTER` and design capacity.
- **Android 8.0+ & Direct OAuth Setup**: Requires Android 8.0 (API 26) or higher; cloud backup uses Google/Microsoft OAuth sign-in, so offline/un-authenticated backups should use **Local Phone Storage** or **CSV Export**.

---

## Screenshots

| Onboarding Intro | Home (Charging) | Home (Discharging) | Power Dashboard |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/onboarding-intro.png" width="180" alt="Onboarding Intro"/> | <img src="docs/screenshots/home-light.png" width="180" alt="Home Charging"/> | <img src="docs/screenshots/home-discharging.png" width="180" alt="Home Discharging"/> | <img src="docs/screenshots/power-dashboard.png" width="180" alt="Charging Dashboard"/> |

| Vitals & Discharge Curve | Cell Health & Habits | Connectivity & App Drain | Settings & Safeguards |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/analytics.png" width="180" alt="Vitals and Discharge Curve"/> | <img src="docs/screenshots/analytics-health.png" width="180" alt="Cell Health and Care"/> | <img src="docs/screenshots/analytics-apps.png" width="180" alt="Connectivity and App Drain"/> | <img src="docs/screenshots/settings-monitor.png" width="180" alt="Settings and Safeguards"/> |

| Calendar Day Detail | 0%–100% Charge Curve | Cloud & Local Sync | Home (AMOLED Dark) |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/calendar-sheet.png" width="180" alt="Calendar Day Detail"/> | <img src="docs/screenshots/curve-graph.png" width="180" alt="0-100 Charging Curve"/> | <img src="docs/screenshots/settings-sync.png" width="180" alt="Cloud and Local Sync"/> | <img src="docs/screenshots/home-amoled.png" width="180" alt="Home AMOLED Dark"/> |

---

## Tech Stack

- **Language**: Kotlin
- **UI**: Material Design 3, ViewBinding, ViewPager2, Navigation Component, `SwipeRefreshLayout`, custom Canvas `AnimatedBatteryView`, `BatteryFlowAnimationView`, `DischargeCurveView`, `TimeAt100ChartView`, `DailyRechargeChartView`, `ChargingTimelineView`, and `OnboardingIllustrationView`
- **Database**: Room (`SQLite`) with KSP + Kotlin Coroutines & Flow (`ChargeSession`, `ChargeTelemetryPoint`, `DischargeSession`, `DischargeSample`, `DailyCareRecord`)
- **Charts & Calendar**: [MPAndroidChart](https://github.com/PhilJay/MPAndroidChart) (`v3.1.0`) & [kizitonwose/Calendar](https://github.com/kizitonwose/Calendar) (`2.5.0`)

---

## Installation

1. Download the latest `.apk` from the [**Releases**](https://github.com/vinaykrofficial/Battery-Stats/releases/latest) page.
2. Open the APK on your Android 8.0+ device and allow installation from your browser/file manager.
3. Grant **Notifications** permission (Android 13+) for live status alerts, **Usage Access** for per-app drain & network breakdown, and set **Settings → Battery optimization** to *Unrestricted* on OEM skins that aggressively kill background services.
4. Future updates can be downloaded and installed directly inside the app via **Settings → Check for updates**.

---

## Building from Source

1. Clone the repository:
   ```bash
   git clone https://github.com/vinaykrofficial/Battery-Stats.git
   ```
2. Open the folder in **Android Studio** (JDK 17, Android SDK 34).
3. Sync Gradle and run on a device/emulator (`./gradlew testDebugUnitTest assembleDebug`).
