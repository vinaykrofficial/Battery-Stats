<div align="center">

<img src="docs/batterytracker_logo_512.png" width="128" height="128" alt="BatteryTracker Logo" />

# Battery Stats (`BatteryTracker`)

**Real-time charging protocols, cell health, discharge timelines, AOD telemetry & private cloud sync for Android.**

[![Download Latest APK](https://img.shields.io/github/v/release/vinaykrofficial/Battery-Stats?label=Download%20APK&color=00A854&style=for-the-badge)](https://github.com/vinaykrofficial/Battery-Stats/releases/latest)
[![Total Downloads](https://img.shields.io/github/downloads/vinaykrofficial/Battery-Stats/total?style=for-the-badge&label=Total%20Downloads&color=2962FF)](https://github.com/vinaykrofficial/Battery-Stats/releases)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-2962FF?style=for-the-badge)
![Target SDK 34](https://img.shields.io/badge/Target%20SDK-34-00A854?style=for-the-badge)
![No Ads / Unlocked](https://img.shields.io/badge/All%20Features-100%25%20Free-1A1D2B?style=for-the-badge)

[Features](#features) • [Pros & Cons](#pros--cons) • [Screenshots](#screenshots) • [Install](#install) • [Tech Stack](#tech-stack)

</div>

---

## Features

| Module | What It Does |
| :--- | :--- |
| **Home & Cell Vitals** | Animated charging/discharging battery view, daily recharge summary, capacity retention bar, cycles, **Health %**, **Care Index**, and **Today's Sessions**. |
| **Charging Dashboard** | Live **Current (`mA`)**, **Voltage (`V`)**, **Power (`W`)**, **Temp (`°C`)**, and auto-detection for **USB-PD/PPS, QC 2.0–5, SuperVOOC/Warp, HyperCharge, SFC, FlashCharge & Qi**. |
| **Vitals & Drain** | **Discharge & Deep Sleep** interactive scrub curve, Screen On/Off rates, **App Drain** with app icons & share bars, **Wi-Fi/Cellular** split, and **100% Endurance** runs. |
| **Cell Health & Dwell** | True **Health %** (`CHARGE_COUNTER` calibrated >95%), **Care Index (`/100`)**, and 7-day **Full-Charge Dwell (`100%`)** capsule chart. |
| **Charge Curves & Calendar** | Dual-axis **0%–100% Current & Voltage** graph synced to the monthly **Calendar**, **Daily Recharge Count**, and **24-Hour Charging Timeline**. |
| **AOD & Dynamic Island** | Selectable **Live `%` Status Icon** (shows exact `%` in AOD tray), **Dynamic Island Plug-In Alert** + floating cutout pill, **AMOLED Charging AOD (`DreamService`)**, and **2×1 / 4×1 Black Widgets**. |
| **Safeguards & Sync** | Custom **Charge Target** (`80%`) & **Thermal** (`42 °C`) alerts, **Google Drive / OneDrive / Local JSON** sync, **CSV export**, **AMOLED Black** theme, and **In-App Updater**. |

---

## Pros & Cons

| Pros | Cons |
| :--- | :--- |
| **All analytics free** — health calibration, 100% endurance runs, deep sleep & app drain unlocked without paywalls or ads. | **OEM battery savers** — aggressive skins require setting BatteryTracker to *Unrestricted* for uninterrupted overnight logging. |
| **Privacy-first** — telemetry stays locally in SQLite; optional backups upload only to your personal Google Drive or OneDrive. | **Android Usage Access** — needed manually to unlock per-app foreground drain, app icons, and Wi-Fi/Cellular byte stats. |
| **Stock AOD + Dynamic alerts** — live numeric `%` icon works on native AOD trays alongside high-priority plug-in capsules & DreamService AOD. | **Hardware-dependent health** — accurate cell capacity calibration requires a charge past 95% and kernel `CHARGE_COUNTER` support. |
| **120Hz custom Canvas UI** — animated launch transition, Plus Jakarta Sans (`tnum`), burn-in pixel shift, and AMOLED `#000000` mode. | **Stock Android AOD widget limit** — 3rd-party lockscreen widgets on AOD require Samsung LockStar or Android 15/16 Lockscreen Hub. |

---

## Screenshots

Fresh captures of BatteryTracker running on an Android emulator. The screens show the app's light and dark themes with the emulator's available battery data.

### Light mode

| Home | Power | Calendar | Analytics | Settings |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/light/home.png" width="160" alt="Home in light mode" /> | <img src="docs/screenshots/light/power.png" width="160" alt="Power in light mode" /> | <img src="docs/screenshots/light/calendar.png" width="160" alt="Calendar in light mode" /> | <img src="docs/screenshots/light/analytics.png" width="160" alt="Analytics in light mode" /> | <img src="docs/screenshots/light/settings.png" width="160" alt="Settings in light mode" /> |

### Dark mode

| Home | Power | Calendar | Analytics | Settings |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/dark/home.png" width="160" alt="Home in dark mode" /> | <img src="docs/screenshots/dark/power.png" width="160" alt="Power in dark mode" /> | <img src="docs/screenshots/dark/calendar.png" width="160" alt="Calendar in dark mode" /> | <img src="docs/screenshots/dark/analytics.png" width="160" alt="Analytics in dark mode" /> | <img src="docs/screenshots/dark/settings.png" width="160" alt="Settings in dark mode" /> |

<details>
<summary>Additional screenshots</summary>

| Onboarding | Charge curves | AOD settings | Sync settings |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/onboarding-intro.png" width="160" alt="Onboarding" /> | <img src="docs/screenshots/curve-graph.png" width="160" alt="Charge curves" /> | <img src="docs/screenshots/settings-aod.png" width="160" alt="AOD settings" /> | <img src="docs/screenshots/settings-sync.png" width="160" alt="Sync settings" /> |

</details>

---

## Install

1. Download the latest APK from [**Releases**](https://github.com/vinaykrofficial/Battery-Stats/releases/latest) and install on **Android 8.0+**.
2. Grant **Notifications** (for live status & Dynamic plug-in alerts) and **Usage Access** (for per-app drain & network breakdown).
3. In **Settings → Background battery access**, choose **Unrestricted** if your device kills background trackers.
4. Update future builds directly in-app via **Settings → Check for updates**.

---

## Tech Stack

- **Core**: Kotlin, Coroutines & Flow, Material 3, ViewBinding, Navigation Component
- **Storage**: Room (`SQLite` + KSP)
- **Visuals**: Custom Canvas Views (`AnimatedBrandLogoView`, `AnimatedBatteryView`, `BatteryFlowAnimationView`, `DischargeCurveView`, `TimeAt100ChartView`, `DailyRechargeChartView`, `ChargingTimelineView`, `BatteryAodView`), [MPAndroidChart](https://github.com/PhilJay/MPAndroidChart), [kizitonwose/Calendar](https://github.com/kizitonwose/Calendar)

```bash
git clone https://github.com/vinaykrofficial/Battery-Stats.git
./gradlew testDebugUnitTest assembleDebug
```
