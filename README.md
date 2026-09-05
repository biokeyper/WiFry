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

Unlike traditional firewalls or VPNs, **all filtering happens 100% locally on your phone**. No traffic is ever routed to external servers, no analytics are collected, and **your IP address remains completely unchanged**.

---

## ✨ Key Features

### 🛡️ Per-App On-Device Firewall
- **Instant App Isolation**: Toggle internet access ON/OFF for individual apps and games with a single switch.
- **Save Mobile Data & Block Ads**: Prevent bandwidth-hungry apps from streaming background data or serving in-game advertisements.
- **Master Firewall Tunnel Toggle**: Easily pause or connect the local firewall VPN tunnel without clearing your per-app blocklists.

### 📡 Network Sentinel Connection Alarm
- **Real-Time Connectivity Monitoring**: Sound an immediate, high-priority alarm the exact moment your Wi-Fi or cellular internet drops or restores.
- **Silent & DND Bypass**: Uses Android `AlarmManager` and full-screen lockscreen overlay (`AlarmDismissActivity`) with squircle action controls to ensure critical alarms fire even when your phone is in deep sleep or silent mode.
- **Customizable Debounce**: Configure delay windows (1.5s – 10s) to eliminate false alarms from momentary signal drops.

### 🎯 Focus Profiles & Game Sanctuary
- **Scheduled Quiet Hours**: Automatically block distracting apps (social media, games, shopping) during work, study, or sleep hours.
- **Per-Profile App Blocklists**: Customize specific app blocklists for individual focus profiles (e.g., Work Profile vs Deep Focus) without configuration conflicts.
- **Game Sanctuary**: Auto-detects installed mobile games and isolates their network access so you can play uninterrupted and ad-free.

### 🔒 Privacy & Reliability First
- **Zero Data Collection**: No user tracking, no sign-ups, no remote telemetry.
- **Background Service Persistence**: Native `SharedPreferences` state persistence, `START_STICKY` foreground services, swipe-away restart handling (`onTaskRemoved`), and `BootReceiver` to auto-resume active Firewall and Sentinel services on device startup (unless explicitly toggled off by user).
- **Battery Optimization Helper**: Built-in permission guide to exclude WiFry from OEM battery killers (Samsung, Xiaomi, OnePlus) for 100% background alarm reliability.
- **Custom Cyber Theme**: Dark cyber-sentinel UI styling with consistent themed alerts and modals.

---

## 🛠️ Tech Stack & Architecture

- **Frontend**: React Native & TypeScript
- **Styling & Navigation**: Custom Cyber Design Tokens (`src/styles/theme.ts`), React Navigation, `react-native-safe-area-context`
- **Native Android Engine (Kotlin)**:
  - `LocalFirewallService.kt`: Local `VpnService` blackhole interface (`10.222.0.1/32`) that drops packet routing for disallowed apps with `SharedPreferences` persistence and `START_STICKY` auto-restart.
  - `NetworkWatcherService.kt`: Dual-stage network connection verification (NetworkCapabilities + TCP socket test to `1.1.1.1:53`) with partial CPU `WakeLock` and background persistence.
  - `AlarmDismissActivity.kt`: Full-screen lockscreen alarm dismissal overlay styled with smooth squircle rounded action buttons.
  - `BootReceiver.kt`: Automatically restores active Firewall and Sentinel services on system reboot (unless toggled off).
  - `AppInventoryModule.kt`: Package scanning & category detection (`ApplicationInfo.CATEGORY_GAME`).
  - `PermissionModule.kt`: Native permission inspector (`POST_NOTIFICATIONS`, `VpnService`, `SCHEDULE_EXACT_ALARM`, Doze Battery Exclusions).

---

## 🚀 Building & Running

### Prerequisites
- Node.js (v18+)
- JDK 17+
- Android SDK (API level 34+)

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

### 3. Build Release APK
To generate an optimized release APK:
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
Distributed under the MIT License. See `LICENSE` for details.
