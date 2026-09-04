import { NativeModules } from 'react-native';

const { FirewallModule, ConnectionMonitorModule, AppInventoryModule, PermissionModule } = NativeModules;

// ─── Types ────────────────────────────────────────────────────────────────────

export interface InstalledApp {
  packageName: string;
  appName: string;
  isSystemApp: boolean;
  isGame: boolean;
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
}

// ─── WiFry Native Bridge ───────────────────────────────────────────────────────

export const WiFryBridge = {

  // ── Firewall ──────────────────────────────────────────────────────────────

  /**
   * Apply firewall block rules for the given package names.
   * Will prompt the Android VPN permission dialog on first run.
   */
  applyBlockRules: (blockedPackages: string[]): Promise<boolean> =>
    FirewallModule.applyBlockRules(blockedPackages),

  /** Stop the firewall and restore internet for all apps. */
  stopFirewall: (): Promise<boolean> =>
    FirewallModule.stopFirewall(),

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

  /** Update monitoring config without restarting the service. */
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

  // ── App Inventory ─────────────────────────────────────────────────────────

  /**
   * Get the list of installed apps with metadata.
   * @param includeSystem - include system apps (default: false)
   */
  getInstalledApps: (includeSystem = false): Promise<InstalledApp[]> =>
    AppInventoryModule.getInstalledApplications(includeSystem),

  // ── Permissions ───────────────────────────────────────────────────────────

  /** Check current status of all critical Android permissions. */
  checkPermissionStatus: (): Promise<PermissionStatus> =>
    PermissionModule ? PermissionModule.checkPermissionStatus() : Promise.resolve({
      postNotifications: true,
      vpnPrepared: true,
      ignoringBatteryOptimizations: true,
      canScheduleExactAlarms: true,
      canDrawOverlays: true,
    }),

  /** Request battery optimization exclusion. */
  requestIgnoreBatteryOptimizations: (): Promise<boolean> =>
    PermissionModule ? PermissionModule.requestIgnoreBatteryOptimizations() : Promise.resolve(true),

  /** Request exact alarm scheduling permission (Android 12+). */
  requestExactAlarmPermission: (): Promise<boolean> =>
    PermissionModule ? PermissionModule.requestExactAlarmPermission() : Promise.resolve(true),

  /** Request overlay / draw over other apps permission. */
  requestOverlayPermission: (): Promise<boolean> =>
    PermissionModule ? PermissionModule.requestOverlayPermission() : Promise.resolve(true),

  /** Open system application settings page. */
  openAppSettings: (): Promise<boolean> =>
    PermissionModule ? PermissionModule.openAppSettings() : Promise.resolve(true),
};
