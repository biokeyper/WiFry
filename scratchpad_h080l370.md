# Scratchpad - Read Gemini Shared Page

## Checklist
- [x] List open browser pages to confirm ID and URL <!-- id: 0 -->
- [x] Capture initial screenshot of the open Gemini share page <!-- id: 1 -->
- [x] Get DOM content of the open page <!-- id: 2 -->
- [ ] Scroll down and capture screenshots/DOM to read full conversation <!-- id: 3 -->
- [ ] Extract user prompt and Gemini's response <!-- id: 4 -->
- [ ] Write response summary <!-- id: 5 -->

## Findings
- Page URL: `https://gemini.google.com/share/02dc0ef48479?skid=37b51d89-1b67-4b39-b393-c7f44f379b4a`
- User Prompt 1 extracted.
- Response 1 part 1 & 2 extracted.
- User Prompt 2 extracted.
- Response 2 part 1 extracted.
- User Prompt 3 extracted.
- Response 3 part 1 extracted.

### Extracted Prompt 1
```
Envision and scope a mobile (react native) app that:
1. Rings using a configurable alarm sound or the default alarm sound already set (or vibrates until the user dismisses) when:
a) the phone loses an internet connection
b) when internet is restored
2. Lists installed apps and can connect or disconnect a specific app or several selected apps (not the entire phone) from Internet connectivity (example some games are playable offline but bombard the user with ads when they get access to internet bandwidth or the user dont want to be distracted by some notifications when they are trying to focus on other apps or work. The user should be able to decide which apps get internet)
```

### Extracted Response 1
```
Here is the product specification and architectural breakdown for this app, tentatively called NetSentry.

Core Architecture & Technical Reality Check
Building this in React Native requires substantial native bridging due to operating system security models:

App-Specific Firewall (Per-App Internet Blocking):
Android: Achievable without root by implementing a local VpnService (like NetGuard). All traffic routes locally through a virtual tun interface; packets originating from UID-selected apps are dropped, while permitted app traffic is forwarded.
iOS: Highly restricted. iOS does not allow per-app packet inspection or filtering without an enterprise MDM profile or the specialized NetworkExtension (NEFilterProvider) entitlement, which Apple rarely approves for consumer App Store apps.
Persistent Connection Alarms: Requires a long-running foreground service (Android) and ConnectivityManager callbacks with WAKE_LOCK and AudioAttributes.USAGE_ALARM so the alarm sounds even in Do Not Disturb or background states.

System Architecture
+-----------------------------------+
|    React Native UI (TSX / Redux)  |
+-----------------+-----------------+
                  | Native Modules / JSI
+-----------------v-----------------+
|       Native Android Engine       |
+--------+-----------------+--------+
         |                 |
+--------v-----------+    +v--------------------+
| Local VPN Service  |    | Foreground Watcher  |
| (Per-App Firewall) |    | (Net Alerts & Alarm)|
+--------------------+    +---------------------+

Functional Breakdown
- Network Alert Engine: Continuous monitoring; triggers loop alarm/vibration on drop or restore; dismiss overlay. (Native Implementation Strategy: NetworkCallback + Foreground Service; MediaPlayer bound to STREAM_ALARM to bypass silent mode.)
- Per-App Firewall: Multi-select apps to block Wi-Fi, Mobile Data, or both; quick batch toggling. (Native Implementation Strategy: Local Android VpnService packet sink: drops TCP/UDP sockets mapped to target package UIDs.)
- App Inventory: Queries non-system + system apps; displays name, icon, and real-time block state. (Native Implementation Strategy: Android PackageManager.getInstalledApplications().)
- Alert Customization: Pick custom sound, ring duration, debounce timer (prevents false alarms on micro-drops). (Native Implementation Strategy: Stores audio URIs with Android RingtoneManager or custom assets via local DB (WatermelonDB / MMKV).)

Implementation Milestones
1. Native Alarm & Listener Setup: Build an Android Foreground Service using ConnectivityManager.NetworkCallback with a 3-5 second debounce buffer. Integrate audio looping with AudioAttributes.FLAG_AUDIBILITY_ENFORCED.
2. Local VPN Layer: Implement the VpnService natively in Kotlin/Java. Route device traffic into a local TUN interface and parse IP headers to selectively drop packets based on UID lookup.
3. React Native Bridge & UI: Create TurboModules / JSI bindings to control the VPN state, list installed packages, and configure audio preferences.
4. Battery & Edge Case Hardening: Implement ignore-battery-optimization prompts (ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) to prevent OEM OS killers (e.g., Xiaomi/Samsung) from killing the listener.
```

### Extracted Prompt 2
```
Let's focus on Android for now. Does the Java/Kotlin implementation have react native alternatives?
```

### Extracted Response 2
```
For most standard app features, ready-made React Native (NPM) packages exist, but the per-app firewall and persistent alarm engine require native Android code.

What Can Be Replaced with React Native Libraries:
- Listing Installed Apps: `react-native-launcher-kit` or `react-native-installed-apps` (Queries package names, app labels, and app icons directly in JS.)
- Alarm / Audio Playback: `react-native-sound` or `react-native-ringtone-manager` (Plays custom/default ringtone sounds.)
- Foreground Service Base: `@supersami/rn-foreground-service` or `react-native-foreground-service` (Keeps an ongoing persistent notification and background execution alive.)
- General Network State: `@react-native-community/netinfo` (Basic network state reads when the JS engine is active.)

What Strictly Requires Custom Java/Kotlin:
There is no off-the-shelf pure JavaScript solution for two critical modules:
1. The Per-App Local Firewall (VpnService)
Existing VPN packages (like `react-native-wireguard-vpn` or OpenVPN wrappers) connect to external remote servers. They do not provide a local, zero-server sinkhole firewall.
To filter network traffic without routing out to an external server, you must write a native Android `android.net.VpnService` that routes device traffic to a local `tun0` interface and uses `VpnService.Builder.addDisallowedApplication(packageName)` or `addAllowedApplication(packageName)`. This configuration is only around 60-80 lines of Kotlin, as Android's built-in VPN builder natively supports per-package inclusion/exclusion.
2. Waking the Audio Alarm from Sleep/Doze:
Standard JavaScript timers and listeners pause when the phone enters Android Doze mode or deep sleep. A native `ConnectivityManager.NetworkCallback` registered inside an Android `Service` (with `WAKE_LOCK` and `AudioAttributes.USAGE_ALARM`) is required to reliably bypass volume/DND restrictions and sound the alarm immediately upon disconnection.
```

### Extracted Prompt 3
```
Yes. But we wont use a third party vpn service. we need a novel implementation specific to this app
```

### Extracted Response 3 (Part 1)
```
To build a 100% self-contained, on-device firewall without any third-party servers, we use a Local Null-Routing (Blackhole) VPN Architecture.

Instead of relaying packets to an external server, our custom VpnService routes only the target apps into a local virtual network interface (tun0) and simply drops the packets (never forwarding them). Unselected apps bypass the VPN entirely and connect directly through standard Wi-Fi/Mobile Data.
```



