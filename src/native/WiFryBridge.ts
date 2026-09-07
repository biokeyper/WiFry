import { NativeModules, NativeEventEmitter } from 'react-native';

const { FirewallModule, ConnectionMonitorModule, AppInventoryModule, PermissionModule, FocusProfileModule } = NativeModules;

// ─── Types ────────────────────────────────────────────────────────────────────

export interface InstalledApp {
  packageName: string;
  appName: string;
  isSystemApp: boolean;
  isGame: boolean;
  /** file:// URI to a cached 48×48 icon PNG, or empty string on failure */
  iconBase64: string;
}

export interface WatcherConfig {
  alertOnLost: boolean;
  alertOnRestored: boolean;
  soundLostUri?: string | null;
  soundRestoredUri?: string | null;
  debounceMs: number;
}

export interface PermissionStatus {
  postNotifications: boolean;
  vpnPrepared: boolean;
  ignoringBatteryOptimizations: boolean;
  canScheduleExactAlarms: boolean;
  canDrawOverlays: boolean;
  /** Android 14+: full-screen (lock-screen) alarm permission. Always true on older versions. */
  canUseFullScreenIntent: boolean;
  /** Alarm stream volume is 0 — the siren would be inaudible. */
  alarmVolumeMuted: boolean;
  /** Do Not Disturb access: lets the alarm bypass DND and lift "Total silence" while ringing. */
  dndAccess: boolean;
}

export interface ConnectionEvent {
  connected: boolean;
}

/** Live tunnel state straight from LocalFirewallService. */
export interface FirewallStatus {
  /** The VPN interface is established right now. */
  running: boolean;
  /** The user's manual tunnel switch is on (persisted natively). */
  manualEnabled: boolean;
  /** Packages currently sunk by the tunnel (manual ∪ active focus profiles). */
  activePackages: string[];
  /** The user's manual blocklist as persisted natively. */
  manualPackages: string[];
  vpnPrepared: boolean;
}

export interface FirewallStateEvent {
  running: boolean;
  count: number;
  manualEnabled: boolean;
}

export interface MonitorStatus {
  running: boolean;
  alarmRinging: boolean;
  alarmTitle: string | null;
  alarmIsLost: boolean;
}

export interface AlarmStateEvent {
  ringing: boolean;
  title: string | null;
  isLost: boolean;
}

// ─── Event Emitter ────────────────────────────────────────────────────────────

let emitter: NativeEventEmitter | null = null;
const getEmitter = (): NativeEventEmitter => {
  if (!emitter) emitter = new NativeEventEmitter(ConnectionMonitorModule);
  return emitter;
};

/**
 * Subscribe to native→JS connection events emitted by NetworkWatcherService.
 *
 * Events:
 *   onConnectionStateChange — initial state on service start
 *   onConnectionLost        — internet dropped
 *   onConnectionRestored    — internet came back
 *
 * Returns an unsubscribe function; call it in useEffect cleanup.
 */
export const onConnectionChange = (
  event: 'onConnectionLost' | 'onConnectionRestored' | 'onConnectionStateChange',
  handler: (e: ConnectionEvent) => void,
): (() => void) => {
  const sub = getEmitter().addListener(event, handler as any);
  return () => sub.remove();
};

/** Fires whenever the Sentinel alarm starts ringing, is dismissed, snoozed, or times out. */
export const onAlarmStateChange = (handler: (e: AlarmStateEvent) => void): (() => void) => {
  const sub = getEmitter().addListener('onAlarmStateChange', handler as any);
  return () => sub.remove();
};

/** Fires whenever the VPN tunnel is established, re-established, or torn down. */
export const onFirewallStateChange = (handler: (e: FirewallStateEvent) => void): (() => void) => {
  const sub = getEmitter().addListener('onFirewallStateChange', handler as any);
  return () => sub.remove();
};

// ─── WiFry Native Bridge ───────────────────────────────────────────────────────

const DEFAULT_PERMISSIONS: PermissionStatus = {
  postNotifications: true,
  vpnPrepared: true,
  ignoringBatteryOptimizations: true,
  canScheduleExactAlarms: true,
  canDrawOverlays: true,
  canUseFullScreenIntent: true,
  alarmVolumeMuted: false,
  dndAccess: true,
};

export const WiFryBridge = {

  // ── Firewall ──────────────────────────────────────────────────────────────

  /**
   * Set the manual blocklist and switch the tunnel on.
   * Will prompt the Android VPN permission dialog on first run.
   */
  applyBlockRules: (blockedPackages: string[]): Promise<boolean> =>
    FirewallModule.applyBlockRules(blockedPackages),

  /** Switch the manual tunnel off (active focus profiles keep their own rules). */
  stopFirewall: (): Promise<boolean> =>
    FirewallModule.stopFirewall(),

  /** Re-apply persisted rules if the tunnel should be up but isn't. Idempotent. */
  syncFirewall: (): Promise<boolean> =>
    FirewallModule.syncFirewall ? FirewallModule.syncFirewall() : Promise.resolve(true),

  /** Live tunnel status — the only trustworthy source for the ACTIVE / PAUSED badge. */
  getFirewallStatus: (): Promise<FirewallStatus> =>
    FirewallModule.getFirewallStatus
      ? FirewallModule.getFirewallStatus()
      : Promise.resolve({ running: false, manualEnabled: false, activePackages: [], manualPackages: [], vpnPrepared: false }),

  // ── Network Sentinel ──────────────────────────────────────────────────────

  /** Start the network watcher with the given configuration. */
  startMonitoring: (config: WatcherConfig): Promise<boolean> =>
    ConnectionMonitorModule.startMonitoring(
      config.alertOnLost,
      config.alertOnRestored,
      config.soundLostUri ?? null,
      config.soundRestoredUri ?? null,
      config.debounceMs,
    ),

  /** Update monitoring config (starts the service if it isn't running). */
  updateMonitoringConfig: (config: WatcherConfig): Promise<boolean> =>
    ConnectionMonitorModule.updateConfig(
      config.alertOnLost,
      config.alertOnRestored,
      config.soundLostUri ?? null,
      config.soundRestoredUri ?? null,
      config.debounceMs,
    ),

  /** Stop the network watcher service. */
  stopMonitoring: (): Promise<boolean> =>
    ConnectionMonitorModule.stopMonitoring(),

  /** Silence the currently playing alarm. */
  dismissAlarm: (): Promise<boolean> =>
    ConnectionMonitorModule.dismissCurrentAlarm(),

  /** Snooze the currently playing alarm for 5 minutes (re-rings if the condition persists). */
  snoozeAlarm: (): Promise<boolean> =>
    ConnectionMonitorModule.snoozeCurrentAlarm
      ? ConnectionMonitorModule.snoozeCurrentAlarm()
      : ConnectionMonitorModule.dismissCurrentAlarm(),

  /** Live watcher + alarm state. */
  getMonitorStatus: (): Promise<MonitorStatus> =>
    ConnectionMonitorModule.getMonitorStatus
      ? ConnectionMonitorModule.getMonitorStatus()
      : Promise.resolve({ running: false, alarmRinging: false, alarmTitle: null, alarmIsLost: false }),

  // ── App Inventory ─────────────────────────────────────────────────────────

  /**
   * Get the list of installed apps with metadata.
   * @param includeSystem - include system apps (default: false)
   */
  getInstalledApps: (includeSystem = false): Promise<InstalledApp[]> =>
    AppInventoryModule.getInstalledApplications(includeSystem),

  // ── Focus Profiles ────────────────────────────────────────────────────────

  /**
   * Persist focus profiles and schedule/cancel AlarmManager triggers natively.
   * Call this whenever profiles are created, updated, or deleted.
   */
  syncFocusProfiles: (profiles: object[]): Promise<boolean> =>
    FocusProfileModule
      ? FocusProfileModule.syncProfiles(JSON.stringify(profiles))
      : Promise.resolve(true),

  /** Cancel all focus profile alarms (e.g. when all profiles deleted). */
  cancelFocusProfiles: (): Promise<boolean> =>
    FocusProfileModule
      ? FocusProfileModule.cancelAll()
      : Promise.resolve(true),

  // ── Permissions ───────────────────────────────────────────────────────────

  /** Check current status of all critical Android permissions. */
  checkPermissionStatus: (): Promise<PermissionStatus> =>
    PermissionModule
      ? PermissionModule.checkPermissionStatus().then((s: Partial<PermissionStatus>) => ({ ...DEFAULT_PERMISSIONS, ...s }))
      : Promise.resolve(DEFAULT_PERMISSIONS),

  /** Request battery optimization exclusion. */
  requestIgnoreBatteryOptimizations: (): Promise<boolean> =>
    PermissionModule ? PermissionModule.requestIgnoreBatteryOptimizations() : Promise.resolve(true),

  /** Request exact alarm scheduling permission (Android 12+). */
  requestExactAlarmPermission: (): Promise<boolean> =>
    PermissionModule ? PermissionModule.requestExactAlarmPermission() : Promise.resolve(true),

  /** Request overlay / draw over other apps permission. */
  requestOverlayPermission: (): Promise<boolean> =>
    PermissionModule ? PermissionModule.requestOverlayPermission() : Promise.resolve(true),

  /** Android 14+: open the "Full screen notifications" toggle for WiFry. */
  requestFullScreenIntentPermission: (): Promise<boolean> =>
    PermissionModule?.requestFullScreenIntentPermission
      ? PermissionModule.requestFullScreenIntentPermission()
      : Promise.resolve(true),

  /** Open the system "Do Not Disturb access" list so the user can allow WiFry. */
  requestDndAccess: (): Promise<boolean> =>
    PermissionModule?.requestDndAccess ? PermissionModule.requestDndAccess() : Promise.resolve(true),

  /** Open WiFry's notification settings page. */
  openNotificationSettings: (): Promise<boolean> =>
    PermissionModule?.openNotificationSettings
      ? PermissionModule.openNotificationSettings()
      : PermissionModule ? PermissionModule.openAppSettings() : Promise.resolve(true),

  /** Open the system VPN settings (to enable Always-on VPN for WiFry). */
  openVpnSettings: (): Promise<boolean> =>
    PermissionModule?.openVpnSettings ? PermissionModule.openVpnSettings() : Promise.resolve(true),

  /** Open system application settings page. */
  openAppSettings: (): Promise<boolean> =>
    PermissionModule ? PermissionModule.openAppSettings() : Promise.resolve(true),
};
