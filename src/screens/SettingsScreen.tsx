import React, { useState, useEffect, useCallback } from 'react';
import {
  View,
  Text,
  Switch,
  StyleSheet,
  ScrollView,
  TouchableOpacity,
  Linking,
  AppState,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { AppStore } from '../store/appStore';
import { WiFryBridge, PermissionStatus } from '../native/WiFryBridge';
import { Colors, Typography, Spacing, Radius } from '../styles/theme';
import { useAlert } from '../components/AlertProvider';

// Read version from package.json to stay in sync automatically
const APP_VERSION: string = require('../../package.json').version;

interface DeveloperApp {
  name: string;
  url: string;
  description: string;
  icon: string;
}

const DEVELOPER_APPS: DeveloperApp[] = [
  {
    name: 'Biokeeper',
    url: 'https://play.google.com/store/apps/details?id=com.biokeeper&hl=en',
    description: 'Personal data & identity preservation vault',
    icon: '🔐',
  },
  {
    name: 'Salama Msichana',
    url: 'https://play.google.com/store/apps/details?id=com.biokeyper.salama',
    description: "Women's safety & emergency response utility",
    icon: '🛡️',
  },
  {
    name: 'BusKing',
    url: 'https://play.google.com/store/apps/details?id=com.buskingapp',
    description: 'Public transit & bus booking assistant',
    icon: '🚌',
  },
  {
    name: 'Wasteless',
    url: 'https://play.google.com/store/apps/details?id=com.josephat.Wasteless',
    description: 'Smart eco tracking & waste reduction manager',
    icon: '🌱',
  },
];

/** One line of the alarm-reliability checklist: status pill or a FIX button. */
const PermRow: React.FC<{
  ok: boolean | undefined;
  label: string;
  desc: string;
  onFix: (() => Promise<boolean>) | null;
  first?: boolean;
}> = ({ ok, label, desc, onFix, first }) => (
  <View style={[styles.row, !first && styles.rowBorderTop]}>
    <View style={styles.rowLabel}>
      <Text style={styles.rowTitle}>{label}</Text>
      <Text style={styles.rowDesc}>{desc}</Text>
    </View>
    {ok === undefined ? (
      <Text style={styles.permPending}>…</Text>
    ) : ok ? (
      <View style={styles.permOk}>
        <Text style={styles.permOkText}>✓ OK</Text>
      </View>
    ) : onFix ? (
      <TouchableOpacity
        style={styles.permFix}
        onPress={() => onFix().catch(() => Linking.openSettings())}
        accessibilityRole="button"
        accessibilityLabel={`Fix ${label}`}
      >
        <Text style={styles.permFixText}>FIX</Text>
      </TouchableOpacity>
    ) : (
      <View style={styles.permWarn}>
        <Text style={styles.permWarnText}>CHECK</Text>
      </View>
    )}
  </View>
);

export const SettingsScreen: React.FC = () => {
  const insets = useSafeAreaInsets();
  const { showAlert } = useAlert();

  const [alertOnLost, setAlertOnLost] = useState(() => AppStore.getAlertOnLost());
  const [alertOnRestored, setAlertOnRestored] = useState(() => AppStore.getAlertOnRestored());
  const [debounceMs, setDebounceMs] = useState(() => AppStore.getDebounceMs());
  const [showSystemApps, setShowSystemApps] = useState(() => AppStore.getShowSystemApps());

  const debounceOptions = [1500, 3000, 3500, 5000, 8000, 10000];

  // Alarm-reliability checklist — refreshed whenever the user comes back from system settings.
  const [perm, setPerm] = useState<PermissionStatus | null>(null);
  const refreshPermissions = useCallback(() => {
    WiFryBridge.checkPermissionStatus().then(setPerm).catch(() => {});
  }, []);
  useEffect(() => {
    refreshPermissions();
    const sub = AppState.addEventListener('change', state => {
      if (state === 'active') refreshPermissions();
    });
    return () => sub.remove();
  }, [refreshPermissions]);

  /** Push updated config to the running Sentinel service if it's active */
  const pushSentinelConfig = async (
    newLost: boolean,
    newRestored: boolean,
    newDebounce: number,
  ) => {
    if (AppStore.getSentinelEnabled()) {
      try {
        await WiFryBridge.updateMonitoringConfig({
          alertOnLost: newLost,
          alertOnRestored: newRestored,
          debounceMs: newDebounce,
        });
      } catch {
        // Sentinel not running — no-op
      }
    }
  };

  const handleAlertOnLostChange = async (v: boolean) => {
    setAlertOnLost(v);
    AppStore.setAlertOnLost(v);
    await pushSentinelConfig(v, alertOnRestored, debounceMs);
  };

  const handleAlertOnRestoredChange = async (v: boolean) => {
    setAlertOnRestored(v);
    AppStore.setAlertOnRestored(v);
    await pushSentinelConfig(alertOnLost, v, debounceMs);
  };

  const handleDebounceChange = async (ms: number) => {
    setDebounceMs(ms);
    AppStore.setDebounceMs(ms);
    await pushSentinelConfig(alertOnLost, alertOnRestored, ms);
  };

  const openAlwaysOnVpnHelp = () => {
    showAlert({
      title: 'Always-on VPN',
      message:
        'WiFry restores the tunnel after a reboot, after the system closes it, and every time you open the app. On phones that block auto-start, Always-on VPN also makes Android start WiFry after a reboot: open VPN settings, tap the gear next to WiFry and enable "Always-on VPN".\n\nDo NOT enable "Block connections without VPN": that would cut internet for every app whenever the tunnel is paused.',
      icon: '🔒',
      cancelText: 'Cancel',
      confirmText: 'Open VPN Settings',
      onConfirm: async () => {
        try {
          await WiFryBridge.openVpnSettings();
        } catch {
          Linking.openSettings();
        }
      },
    });
  };

  const openOemAutoStartSettings = () => {
    showAlert({
      title: 'OEM Auto-Start Settings',
      message:
        'On some phones (Xiaomi, Samsung, Oppo, Vivo), the system disables background services from auto-starting after a reboot. Open App Settings and look for "Auto-start" or "Background activity" to whitelist WiFry.',
      icon: '🔋',
      cancelText: 'Cancel',
      confirmText: 'Open App Settings',
      onConfirm: async () => {
        try {
          await WiFryBridge.openAppSettings();
        } catch {
          Linking.openSettings();
        }
      },
    });
  };

  const openAppStoreLink = (url: string) => {
    Linking.openURL(url).catch(() => {});
  };

  return (
    <View style={[styles.root, { paddingTop: Math.max(insets.top + 8, 44) }]}>
      <Text style={styles.pageTitle}>Settings</Text>

      <ScrollView showsVerticalScrollIndicator={false}>
        {/* ── Sentinel Alerts ── */}
        <Text style={styles.sectionLabel}>NETWORK SENTINEL</Text>
        <View style={styles.card}>
          <View style={styles.row}>
            <View style={styles.rowLabel}>
              <Text style={styles.rowTitle}>🔴  Alarm on disconnect</Text>
              <Text style={styles.rowDesc}>Sound alarm when internet is lost</Text>
            </View>
            <Switch
              value={alertOnLost}
              onValueChange={handleAlertOnLostChange}
              trackColor={{ false: Colors.border, true: Colors.dangerDark }}
              thumbColor={alertOnLost ? Colors.danger : Colors.textMuted}
              accessibilityLabel="Alarm on disconnect"
              accessibilityRole="switch"
            />
          </View>
          <View style={[styles.row, styles.rowBorderTop]}>
            <View style={styles.rowLabel}>
              <Text style={styles.rowTitle}>🟢  Alarm on reconnect</Text>
              <Text style={styles.rowDesc}>Sound alarm when internet is restored</Text>
            </View>
            <Switch
              value={alertOnRestored}
              onValueChange={handleAlertOnRestoredChange}
              trackColor={{ false: Colors.border, true: Colors.successDark }}
              thumbColor={alertOnRestored ? Colors.success : Colors.textMuted}
              accessibilityLabel="Alarm on reconnect"
              accessibilityRole="switch"
            />
          </View>
        </View>

        {/* ── Debounce Delay ── */}
        <Text style={styles.sectionLabel}>DEBOUNCE DELAY</Text>
        <View style={styles.card}>
          <Text style={styles.rowDesc}>
            Prevents false alarms from momentary signal drops. A higher delay means fewer false alarms but slightly slower detection.
          </Text>
          <View style={styles.chipRow}>
            {debounceOptions.map(ms => (
              <TouchableOpacity
                key={ms}
                style={[styles.chip, debounceMs === ms && styles.chipActive]}
                onPress={() => handleDebounceChange(ms)}
                accessibilityRole="radio"
                accessibilityState={{ selected: debounceMs === ms }}
                accessibilityLabel={`${ms >= 1000 ? `${ms / 1000} seconds` : `${ms} milliseconds`} debounce`}
              >
                <Text style={[styles.chipText, debounceMs === ms && styles.chipTextActive]}>
                  {ms >= 1000 ? `${ms / 1000}s` : `${ms}ms`}
                </Text>
              </TouchableOpacity>
            ))}
          </View>
        </View>

        {/* ── Alarm Reliability Checklist ── */}
        <Text style={styles.sectionLabel}>ALARM RELIABILITY</Text>
        <View style={styles.card}>
          <Text style={[styles.rowDesc, styles.reliabilityIntro]}>
            For the Sentinel alarm to take over the lock screen and show DISMISS / SNOOZE while WiFry is in the background, Android needs all of these:
          </Text>
          <PermRow
            first
            ok={perm?.postNotifications}
            label="🔔  Notifications"
            desc="Delivers the alarm and its controls"
            onFix={WiFryBridge.openNotificationSettings}
          />
          <PermRow
            ok={perm?.canUseFullScreenIntent}
            label="📱  Full-screen alarms"
            desc="Android 14+: show the alarm over the lock screen"
            onFix={WiFryBridge.requestFullScreenIntentPermission}
          />
          <PermRow
            ok={perm?.canDrawOverlays}
            label="🪟  Display over other apps"
            desc="Pop the alarm up while another app is open"
            onFix={WiFryBridge.requestOverlayPermission}
          />
          <PermRow
            ok={perm?.dndAccess}
            label="🌙  Do Not Disturb access"
            desc="Ring through DND, even Total silence, while the alarm is active"
            onFix={WiFryBridge.requestDndAccess}
          />
          <PermRow
            ok={perm?.ignoringBatteryOptimizations}
            label="⚡  Battery unrestricted"
            desc="Keeps the Sentinel alive in deep sleep"
            onFix={WiFryBridge.requestIgnoreBatteryOptimizations}
          />
          <PermRow
            ok={perm?.canScheduleExactAlarms}
            label="⏰  Exact alarms"
            desc="Precise snooze and Focus Profile boundaries"
            onFix={WiFryBridge.requestExactAlarmPermission}
          />
          <PermRow
            ok={perm ? !perm.alarmVolumeMuted : undefined}
            label="🔊  Alarm volume"
            desc="The siren plays on the Alarm stream — don't mute it"
            onFix={null}
          />
        </View>

        {/* ── Firewall Persistence ── */}
        <Text style={styles.sectionLabel}>FIREWALL PERSISTENCE</Text>
        <View style={styles.card}>
          <Text style={styles.rowDesc}>
            The tunnel is restored after a reboot and if the system closes WiFry in the background. If your phone blocks auto-start, also enable Always-on VPN for WiFry. After a force stop, open WiFry to restore it.
          </Text>
          <TouchableOpacity
            style={styles.actionBtn}
            onPress={openAlwaysOnVpnHelp}
            accessibilityRole="button"
            accessibilityLabel="Open VPN settings to enable always-on VPN"
          >
            <Text style={styles.actionBtnText}>🔒  Set Up Always-on VPN</Text>
          </TouchableOpacity>
        </View>

        {/* ── App List ── */}
        <Text style={styles.sectionLabel}>APP LIST</Text>
        <View style={styles.card}>
          <View style={styles.row}>
            <View style={styles.rowLabel}>
              <Text style={styles.rowTitle}>Show system apps</Text>
              <Text style={styles.rowDesc}>Include pre-installed system packages in the firewall list</Text>
            </View>
            <Switch
              value={showSystemApps}
              onValueChange={v => {
                setShowSystemApps(v);
                AppStore.setShowSystemApps(v);
              }}
              trackColor={{ false: Colors.border, true: Colors.primaryDark }}
              thumbColor={showSystemApps ? Colors.primary : Colors.textMuted}
              accessibilityLabel="Show system apps"
              accessibilityRole="switch"
            />
          </View>
        </View>

        {/* ── OEM Auto-Start ── */}
        <Text style={styles.sectionLabel}>BACKGROUND RELIABILITY (OEM)</Text>
        <View style={styles.card}>
          <Text style={styles.rowDesc}>
            Xiaomi (MIUI), Oppo (ColorOS), Samsung (One UI), and Vivo (FunTouch) disable third-party services from starting after reboot by default. WiFry won't restore automatically after a restart unless you whitelist it in your phone's auto-start manager.
          </Text>
          <TouchableOpacity
            style={[styles.actionBtn, styles.autoStartBtn]}
            onPress={openOemAutoStartSettings}
            accessibilityRole="button"
            accessibilityLabel="Open app settings for auto-start whitelist"
          >
            <Text style={styles.actionBtnText}>🔋  Open App Settings</Text>
          </TouchableOpacity>
        </View>

        {/* ── About ── */}
        <Text style={styles.sectionLabel}>ABOUT</Text>
        <View style={styles.card}>
          <Text style={styles.rowTitle}>WiFry v{APP_VERSION}</Text>
          <Text style={styles.rowDesc}>Zero-server on-device network guardian.</Text>
          <Text style={[styles.rowDesc, styles.aboutDetails]}>
            All firewall operations are 100% on-device. No traffic is routed to external servers. No analytics. No account required.
          </Text>

          <View style={styles.aboutDivider} />

          <Text style={styles.aboutHeader}>What WiFry Does:</Text>

          <View style={styles.bulletRow}>
            <Text style={styles.bulletIcon}>🛡️</Text>
            <Text style={styles.bulletText}>
              <Text style={styles.boldText}>On-Device Firewall:</Text> Turn off internet access for any app or game with one switch to save mobile data, block unwanted ads, and eliminate background distractions.
            </Text>
          </View>

          <View style={styles.bulletRow}>
            <Text style={styles.bulletIcon}>🔔</Text>
            <Text style={styles.bulletText}>
              <Text style={styles.boldText}>Network Sentinel:</Text> Rings an alarm the exact moment your Wi-Fi or internet connection drops or reconnects so you never go offline silently.
            </Text>
          </View>

          <View style={styles.bulletRow}>
            <Text style={styles.bulletIcon}>🎯</Text>
            <Text style={styles.bulletText}>
              <Text style={styles.boldText}>Focus &amp; Game Sanctuary:</Text> Create customized schedules or auto-isolate games for quiet, uninterrupted focus.
            </Text>
          </View>

          <View style={styles.badgeCard}>
            <Text style={styles.badgeText}>💚 100% Free • No Ads • No Subscriptions • Zero Data Tracking</Text>
          </View>
        </View>

        {/* ── Other Apps by the Developer ── */}
        <Text style={styles.sectionLabel}>OTHER APPS BY THE DEVELOPER</Text>
        <View style={styles.card}>
          {DEVELOPER_APPS.map((app, index) => (
            <TouchableOpacity
              key={app.name}
              style={[styles.appRow, index > 0 && styles.rowBorderTop]}
              onPress={() => openAppStoreLink(app.url)}
              activeOpacity={0.7}
              accessibilityRole="link"
              accessibilityLabel={`${app.name} on Play Store`}
              accessibilityHint={app.description}
            >
              <View style={styles.appIconBg}>
                <Text style={styles.appIconText}>{app.icon}</Text>
              </View>
              <View style={styles.appInfo}>
                <View style={styles.appNameRow}>
                  <Text style={styles.appName}>{app.name}</Text>
                  <View style={styles.storeBadge}>
                    <Text style={styles.storeBadgeText}>Play Store ↗</Text>
                  </View>
                </View>
                <Text style={styles.appDesc}>{app.description}</Text>
              </View>
            </TouchableOpacity>
          ))}
        </View>

        <View style={styles.bottomSpacer} />
      </ScrollView>
    </View>
  );
};

const styles = StyleSheet.create({
  reliabilityIntro: {
    marginBottom: 6,
  },
  autoStartBtn: {
    marginTop: 12,
  },
  aboutDetails: {
    marginTop: 8,
  },
  bottomSpacer: {
    height: 120,
  },
  root: {
    flex: 1,
    backgroundColor: Colors.bg,
    paddingHorizontal: Spacing.lg,
    paddingTop: 48,
  },
  pageTitle: {
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes['2xl'],
    fontWeight: Typography.fontWeights.extrabold,
    marginBottom: Spacing.xl,
  },
  sectionLabel: {
    color: Colors.textMuted,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.bold,
    letterSpacing: 1.2,
    marginBottom: Spacing.sm,
    marginTop: Spacing.lg,
  },
  card: {
    backgroundColor: Colors.bgCard,
    borderRadius: Radius.lg,
    padding: Spacing.lg,
    borderWidth: 1,
    borderColor: Colors.border,
  },
  row: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    paddingVertical: 6,
  },
  rowBorderTop: {
    borderTopWidth: 1,
    borderTopColor: Colors.border,
    marginTop: 8,
    paddingTop: 14,
  },
  rowLabel: {
    flex: 1,
    paddingRight: 12,
  },
  rowTitle: {
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes.base,
    fontWeight: Typography.fontWeights.semibold,
  },
  rowDesc: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.sm,
    marginTop: 2,
    lineHeight: 18,
  },
  chipRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginTop: 12,
  },
  chip: {
    paddingHorizontal: 14,
    paddingVertical: 7,
    borderRadius: Radius.full,
    borderWidth: 1,
    borderColor: Colors.border,
    backgroundColor: Colors.bgInput,
  },
  chipActive: {
    borderColor: Colors.primary,
    backgroundColor: Colors.primaryGlow,
  },
  chipText: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.sm,
    fontWeight: Typography.fontWeights.medium,
  },
  chipTextActive: {
    color: Colors.primary,
    fontWeight: Typography.fontWeights.bold,
  },
  actionBtn: {
    backgroundColor: Colors.primaryGlow,
    borderRadius: Radius.md,
    borderWidth: 1,
    borderColor: Colors.primary,
    paddingVertical: 12,
    alignItems: 'center',
    marginTop: 12,
  },
  actionBtnText: {
    color: Colors.primary,
    fontWeight: Typography.fontWeights.bold,
    fontSize: Typography.fontSizes.base,
  },
  permPending: {
    color: Colors.textMuted,
    fontSize: Typography.fontSizes.base,
  },
  permOk: {
    backgroundColor: Colors.successBg,
    borderWidth: 1,
    borderColor: Colors.success,
    borderRadius: Radius.full,
    paddingHorizontal: 10,
    paddingVertical: 4,
  },
  permOkText: {
    color: Colors.success,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.bold,
  },
  permFix: {
    backgroundColor: Colors.warningBg,
    borderWidth: 1,
    borderColor: Colors.warning,
    borderRadius: Radius.full,
    paddingHorizontal: 14,
    paddingVertical: 5,
  },
  permFixText: {
    color: Colors.warning,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.extrabold,
    letterSpacing: 1,
  },
  permWarn: {
    backgroundColor: Colors.warningBg,
    borderWidth: 1,
    borderColor: Colors.warning,
    borderRadius: Radius.full,
    paddingHorizontal: 10,
    paddingVertical: 4,
  },
  permWarnText: {
    color: Colors.warning,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.bold,
  },
  aboutDivider: {
    height: 1,
    backgroundColor: Colors.border,
    marginVertical: 14,
  },
  aboutHeader: {
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes.sm,
    fontWeight: Typography.fontWeights.bold,
    marginBottom: 8,
  },
  bulletRow: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    marginBottom: 10,
    paddingRight: 8,
  },
  bulletIcon: {
    fontSize: 16,
    marginRight: 8,
    marginTop: 1,
  },
  bulletText: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.sm,
    lineHeight: 19,
    flex: 1,
  },
  boldText: {
    color: Colors.textPrimary,
    fontWeight: Typography.fontWeights.bold,
  },
  badgeCard: {
    backgroundColor: 'rgba(0, 210, 255, 0.08)',
    borderWidth: 1,
    borderColor: 'rgba(0, 210, 255, 0.25)',
    borderRadius: Radius.md,
    paddingVertical: 10,
    paddingHorizontal: 12,
    marginTop: 8,
    alignItems: 'center',
  },
  badgeText: {
    color: Colors.primary,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.bold,
    textAlign: 'center',
  },
  appRow: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingVertical: 10,
  },
  appIconBg: {
    width: 44,
    height: 44,
    borderRadius: 12,
    backgroundColor: Colors.bgInput,
    borderWidth: 1,
    borderColor: Colors.border,
    justifyContent: 'center',
    alignItems: 'center',
    marginRight: 12,
  },
  appIconText: {
    fontSize: 22,
  },
  appInfo: {
    flex: 1,
  },
  appNameRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  appName: {
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes.base,
    fontWeight: Typography.fontWeights.bold,
  },
  storeBadge: {
    backgroundColor: Colors.primaryGlow,
    borderWidth: 1,
    borderColor: Colors.primary,
    paddingHorizontal: 8,
    paddingVertical: 3,
    borderRadius: Radius.full,
  },
  storeBadgeText: {
    color: Colors.primary,
    fontSize: 10,
    fontWeight: Typography.fontWeights.bold,
  },
  appDesc: {
    color: Colors.textMuted,
    fontSize: Typography.fontSizes.xs,
    marginTop: 2,
  },
});
