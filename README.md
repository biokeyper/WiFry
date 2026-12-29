# WiFry — On-Device Network Guardian & App Firewall

<p align="center">
  <img src="android/app/src/main/res/mipmap-xxhdpi/ic_launcher.png" width="128" height="128" alt="WiFry Logo" />
</p>

<p align="center">
  <strong>Zero-Server • 100% On-Device • 100% Free • No Ads • No Accounts • Zero Data Tracking</strong>
</p>

---

## 🛡️ About WiFry

**WiFry** (`com.wifry`) is a privacy-first, zero-server Android application designed to give users total control over their network connection and per-app internet access. 

Unlike traditional firewalls or VPNs, **all filtering happens 100% locally on your phone**. Your traffic is never routed through an external server, no analytics are collected, and **your IP address remains completely unchanged**. WiFry's only connections of its own are the Network Sentinel's reachability checks, which open and close a connection to `1.1.1.1` or `8.8.8.8` without sending any data.

---

## ✨ Key Features

### 🛡️ Per-App On-Device Firewall
- **Instant App Isolation**: Toggle internet access ON/OFF for individual apps and games with a single switch.
- **Bulk Selection**: Isolate every listed app at once with **Select all** (or just your search results), or every listed app but the ones you pick with **All except…**.
- **Save Mobile Data & Block Ads**: Prevent bandwidth-hungry apps from streaming background data or serving in-game advertisements.
- **Master Firewall Tunnel Toggle**: Easily pause or connect the local firewall VPN tunnel without clearing your per-app blocklists.

### 📡 Network Sentinel Connection Alarm
- **Real-Time Connectivity Monitoring**: Sound a high-priority alarm when your internet connection drops or comes back, once the change has lasted past the debounce delay.
- **Silent & DND Bypass**: Plays on the alarm channel with a full-screen lockscreen overlay (`AlarmDismissActivity`), so it rings in silent mode and Do Not Disturb. Bypassing "Total silence" needs Do Not Disturb access, and the alarm volume must be above zero.
- **Snooze**: Rings again after 5 minutes if the connection state that triggered the alarm hasn't changed.
- **Customizable Debounce**: Configure delay windows (1.5s – 10s) to eliminate false alarms from momentary signal drops.

### 🎯 Focus Profiles & Game Sanctuary
- **Scheduled Quiet Hours**: Automatically block distracting apps (social media, games, shopping) during work, study, or sleep hours.
- **Per-Profile App Blocklists**: Customize specific app blocklists for individual focus profiles (e.g., Work Profile vs Deep Focus) without configuration conflicts.
- **Game Sanctuary**: Auto-detects installed mobile games and isolates their network access so you can play uninterrupted and ad-free.

### 🔒 Privacy & Reliability First
- **Zero Data Collection**: No user tracking, no sign-ups, no remote telemetry.
- **Automatic Recovery**: The firewall and Sentinel come back after a reboot, an app update, a swipe-away, or Android closing WiFry in the background, unless you switched them off.
- **Respects Other VPNs**: Android allows one active VPN at a time. WiFry replaces another VPN app only when you switch the firewall on yourself.
- **Battery Optimization Helper**: Built-in permission guide to exclude WiFry from OEM battery killers (Samsung, Xiaomi, OnePlus) for more reliable background operation.
- **Custom Cyber Theme**: Dark cyber-sentinel UI styling with consistent themed alerts and modals.

### ⚠️ Known Limits
- Isolated apps can be online briefly while the firewall recovers: usually a few seconds after Android closes WiFry, and about 40 seconds after a reboot (measured on an Android 14 emulator).
- After a **force stop**, nothing restarts until you open WiFry.
- Phones that block auto-start may keep WiFry off after a reboot. Allow auto-start for WiFry, or enable Android's **Always-on VPN** for it. Settings has shortcuts for both.

---

## 🛠️ Tech Stack & Architecture

- **Frontend**: React Native & TypeScript
- **Styling & Navigation**: Custom Cyber Design Tokens (`src/styles/theme.ts`), a built-in tab navigator (`src/navigation/AppNavigator.tsx`), `react-native-safe-area-context`
- **App State**: `@react-native-async-storage/async-storage` (`src/store/appStore.ts`), with a native `SharedPreferences` copy so services can restart without the UI
- **Native Android Engine (Kotlin)**:
  - `LocalFirewallService.kt`: Local `VpnService` blackhole interface (`10.222.0.1/32`, plus IPv6). Only isolated apps are routed into it, and their packets are dropped.
  - `FirewallController.kt`: Single entry point that merges manual rules with active focus profiles, checks VPN consent and other active VPNs, then starts or stops the tunnel.
  - `GuardService.kt`: Restores the tunnel and the Sentinel about a second after Android kills the process, because their own `START_STICKY` restarts are unreliable or get slower each time.
  - `FirewallWatchdogReceiver.kt`: Checks about every 15 minutes that the tunnel is still up, as a fallback.
  - `NetworkWatcherService.kt`: Dual-stage network connection verification (NetworkCapabilities + TCP socket test to `1.1.1.1:53`, then `8.8.8.8:53`) with partial CPU `WakeLock` and background persistence.
  - `AlarmDismissActivity.kt`: Full-screen lockscreen alarm dismissal overlay styled with smooth squircle rounded action buttons.
  - `BootReceiver.kt`: Restores active Firewall and Sentinel services (unless toggled off) and reschedules focus profiles after a reboot or an app update.
  - `FocusProfileReceiver.kt`: Applies focus profiles at their start and end times.
  - `AppInventoryModule.kt`: Package scanning & category detection (`ApplicationInfo.CATEGORY_GAME`).
  - `PermissionModule.kt`: Native permission inspector (notifications, VPN consent, exact alarms, battery optimization, display over other apps, full-screen alarms, Do Not Disturb access).

---

## 🚀 Building & Running

### Prerequisites
- Node.js 22.13+ or 24.3+
- JDK 17+
- Android SDK Platform 36 and NDK 27.1.12297006

WiFry runs on Android 7.0 (API 24) and later.

### 1. Install Dependencies
```bash
npm install
```

### 2. Run Debug Build
Connect an Android device via USB debugging or start an emulator, then run:
```bash
# Start Metro bundler
npm start

# In a new terminal, build & install debug APK
npm run android
```

### 3. Run Checks
```bash
npm test
npm run lint
npx tsc --noEmit
```

### 4. Build Release APK
Release builds are signed with your upload key when these are set in `~/.gradle/gradle.properties` (or as environment variables). Never commit them:
```properties
WIFRY_UPLOAD_STORE_FILE=/absolute/path/to/upload-key.jks
WIFRY_UPLOAD_STORE_PASSWORD=...
WIFRY_UPLOAD_KEY_ALIAS=...
WIFRY_UPLOAD_KEY_PASSWORD=...
```
Without them the build falls back to the debug key, which is fine for local testing but must not be published.

```bash
cd android
./gradlew assembleRelease
```
The compiled APK will be located at:
`android/app/build/outputs/apk/release/app-release.apk`

---

## 📱 Other Apps by the Developer

Explore other tools created by the developer on the Google Play Store:

- 🔐 **[Biokeeper](https://play.google.com/store/apps/details?id=com.biokeeper&hl=en)** — Personal data & identity preservation vault.
- 🛡️ **[Salama Msichana](https://play.google.com/store/apps/details?id=com.biokeyper.salama)** — Women’s safety & emergency response utility.
- 🚌 **[BusKing](https://play.google.com/store/apps/details?id=com.buskingapp)** — Public transit & bus booking assistant.
- 🌱 **[Wasteless](https://play.google.com/store/apps/details?id=com.josephat.Wasteless)** — Smart eco tracking & waste reduction manager.

---

## 📄 License
Copyright © 2026 BioKeyPer Inc.

WiFry is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License, version 3 (GPL-3.0). It comes with no warranty. See [`LICENSE`](LICENSE) for the full text.
