import React, { useState, useEffect, useCallback, useMemo, useRef } from 'react';
import {
  View,
  Text,
  Switch,
  TouchableOpacity,
  StyleSheet,
  ActivityIndicator,
  StatusBar,
  Animated,
  FlatList,
  KeyboardAvoidingView,
  RefreshControl,
  Platform,
  AppState,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import {
  WiFryBridge,
  InstalledApp,
  AlarmStateEvent,
  onAlarmStateChange,
  onFirewallStateChange,
} from '../native/WiFryBridge';
import { AppStore } from '../store/appStore';
import { Colors, Typography, Spacing, Radius } from '../styles/theme';
import AppListItem from '../components/AppListItem';
import { AppPickerToolbar } from '../components/AppPickerToolbar';
import { useAppPicker } from '../components/useAppPicker';
import { useAlert } from '../components/AlertProvider';
import { deselectAll, selectAll } from '../utils/appSelection';

/** A missing permission / setting that would stop the Sentinel alarm from reaching the user. */
interface SentinelIssue {
  key: 'notifications' | 'fsi' | 'overlay' | 'dnd' | 'battery' | 'volume';
  label: string;
  explanation: string;
  fix: (() => Promise<boolean>) | null;
}

interface Props {
  /** False while another tab is showing (screens stay mounted). */
  isActive: boolean;
}

export const DashboardScreen: React.FC<Props> = ({ isActive }) => {
  const insets = useSafeAreaInsets();
  const { showAlert } = useAlert();

  // App inventory
  const [apps, setApps] = useState<InstalledApp[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const picker = useAppPicker(apps, isActive);

  // Firewall state
  const [blockedPackages, setBlockedPackages] = useState<Set<string>>(
    () => new Set(AppStore.getBlockedPackages()),
  );
  // ACTIVE/PAUSED is owned by the native VPN service — never inferred from the saved blocklist.
  const [firewallActive, setFirewallActive] = useState(false);
  const [sanctuaryActive, setSanctuaryActive] = useState(
    () => AppStore.getSanctuaryActive(),
  );

  // Sentinel state
  const [alertOnLost, setAlertOnLost] = useState(() => AppStore.getAlertOnLost());
  const [alertOnRestored, setAlertOnRestored] = useState(() => AppStore.getAlertOnRestored());
  const [sentinelEnabled, setSentinelEnabled] = useState(() => AppStore.getSentinelEnabled());
  const [alarm, setAlarm] = useState<AlarmStateEvent>({ ringing: false, title: null, isLost: false });
  const [sentinelIssues, setSentinelIssues] = useState<SentinelIssue[]>([]);

  // Animated pulse for sentinel active indicator
  const pulseAnim = useRef(new Animated.Value(1)).current;

  useEffect(() => {
    loadApps();
    if (sentinelEnabled) startSentinel();
    startPulse();
    StatusBar.setBarStyle('light-content', true);
    if (Platform.OS === 'android') {
      (StatusBar as any).setBackgroundColor?.(Colors.bg, true);
    }

    // Native services own the truth for tunnel + alarm state. Sync now, on every
    // return to foreground, and live via events.
    syncNativeState();
    const unsubFirewall = onFirewallStateChange(e => setFirewallActive(e.running));
    const unsubAlarm = onAlarmStateChange(e => setAlarm(e));
    const appStateSub = AppState.addEventListener('change', state => {
      if (state === 'active') syncNativeState();
    });

    return () => {
      unsubFirewall();
      unsubAlarm();
      appStateSub.remove();
    };
    // Mount-only by design: services are re-synced via AppState + native events.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  /**
   * Self-heal + read back. syncFirewall re-establishes the tunnel if the manual switch is
   * on but the service is gone (OEM blocked BOOT_COMPLETED, process killed, etc.), which is
   * what previously left the toggle ON while the tunnel was functionally off.
   */
  const syncNativeState = async () => {
    try {
      await WiFryBridge.syncFirewall();
      const [fw, mon] = await Promise.all([
        WiFryBridge.getFirewallStatus(),
        WiFryBridge.getMonitorStatus(),
      ]);
      // manualEnabled covers the brief window between sync and establish(); the
      // onFirewallStateChange event corrects it if establish() fails.
      setFirewallActive(fw.running || fw.manualEnabled);
      setAlarm({ ringing: mon.alarmRinging, title: mon.alarmTitle, isLost: mon.alarmIsLost });
    } catch (e) {
      console.warn('Native state sync failed', e);
    }
    refreshSentinelIssues();
  };

  const refreshSentinelIssues = async () => {
    try {
      const s = await WiFryBridge.checkPermissionStatus();
      const issues: SentinelIssue[] = [];
      if (!s.postNotifications) {
        issues.push({
          key: 'notifications',
          label: 'Notifications are off',
          explanation:
            'The alarm, its DISMISS / SNOOZE buttons and the lock-screen overlay are delivered through a notification. Enable notifications for WiFry.',
          fix: WiFryBridge.openNotificationSettings,
        });
      }
      if (!s.canUseFullScreenIntent) {
        issues.push({
          key: 'fsi',
          label: 'Full-screen alarms not allowed',
          explanation:
            'Android 14+ only lets the alarm take over the lock screen when "Full screen notifications" is allowed for WiFry.',
          fix: WiFryBridge.requestFullScreenIntentPermission,
        });
      }
      if (!s.canDrawOverlays) {
        issues.push({
          key: 'overlay',
          label: 'Display over other apps is off',
          explanation:
            'Allow WiFry to display over other apps so the alarm screen can pop up while you are using another app.',
          fix: WiFryBridge.requestOverlayPermission,
        });
      }
      if (!s.dndAccess) {
        issues.push({
          key: 'dnd',
          label: 'Do Not Disturb can mute the alarm',
          explanation:
            'Grant WiFry Do Not Disturb access so the alarm and its lock-screen overlay get through Do Not Disturb — including "Total silence", which WiFry lifts only while the alarm rings.',
          fix: WiFryBridge.requestDndAccess,
        });
      }
      if (!s.ignoringBatteryOptimizations) {
        issues.push({
          key: 'battery',
          label: 'Battery optimization may kill the Sentinel',
          explanation:
            'Exclude WiFry from battery optimization so the Sentinel keeps watching in deep sleep.',
          fix: WiFryBridge.requestIgnoreBatteryOptimizations,
        });
      }
      if (s.alarmVolumeMuted) {
        issues.push({
          key: 'volume',
          label: 'Alarm volume is muted',
          explanation: 'Raise the Alarm volume in your phone\'s sound settings — the siren plays on the alarm stream.',
          fix: null,
        });
      }
      setSentinelIssues(issues);
    } catch {
      // Permission check unavailable — nothing to show
    }
  };

  const promptFixIssue = (issue: SentinelIssue) => {
    showAlert({
      title: 'Alarm Reliability',
      message: issue.explanation,
      icon: '⚠️',
      confirmText: issue.fix ? 'Open Settings' : 'OK',
      cancelText: issue.fix ? 'Later' : undefined,
      onConfirm: () => {
        issue.fix?.().catch(() => {});
      },
    });
  };

  const dismissAlarm = () => {
    setAlarm(prev => ({ ...prev, ringing: false }));
    WiFryBridge.dismissAlarm().catch(() => {});
  };

  const snoozeAlarm = () => {
    setAlarm(prev => ({ ...prev, ringing: false }));
    WiFryBridge.snoozeAlarm().catch(() => {});
  };

  const startPulse = () => {
    Animated.loop(
      Animated.sequence([
        Animated.timing(pulseAnim, { toValue: 1.15, duration: 900, useNativeDriver: true }),
        Animated.timing(pulseAnim, { toValue: 1, duration: 900, useNativeDriver: true }),
      ]),
    ).start();
  };

  const loadApps = async (showRefresh = false) => {
    try {
      if (showRefresh) setRefreshing(true);
      else setIsLoading(true);
      const list = await WiFryBridge.getInstalledApps(AppStore.getShowSystemApps());
      list.sort((a, b) => a.appName.localeCompare(b.appName));
      setApps(list);
    } catch {
      showAlert({
        title: 'Error',
        message: 'Failed to load installed apps.',
        icon: '⚠️',
        confirmText: 'OK',
      });
    } finally {
      setIsLoading(false);
      setRefreshing(false);
    }
  };

  const startSentinel = async () => {
    try {
      await WiFryBridge.startMonitoring({
        alertOnLost,
        alertOnRestored,
        debounceMs: AppStore.getDebounceMs(),
        soundLostUri: AppStore.getSoundLostUri(),
        soundRestoredUri: AppStore.getSoundRestoredUri(),
      });
    } catch (e) {
      console.warn('Sentinel start failed', e);
    }
  };

  const toggleSentinel = async (enabled: boolean) => {
    setSentinelEnabled(enabled);
    AppStore.setSentinelEnabled(enabled);
    if (enabled) {
      await startSentinel();
      await refreshSentinelIssues();
    } else {
      setAlarm({ ringing: false, title: null, isLost: false });
      await WiFryBridge.stopMonitoring();
    }
  };

  // Nudge once when the user turns the Sentinel on and a fixable blocker exists.
  const promptedOnEnable = useRef(false);
  useEffect(() => {
    if (!sentinelEnabled || promptedOnEnable.current) return;
    const fixable = sentinelIssues.find(i => i.fix && (i.key === 'fsi' || i.key === 'notifications'));
    if (fixable) {
      promptedOnEnable.current = true;
      promptFixIssue(fixable);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sentinelEnabled, sentinelIssues]);

  const updateSentinelAlert = async (field: 'lost' | 'restored', value: boolean) => {
    let newLost = alertOnLost;
    let newRestored = alertOnRestored;
    if (field === 'lost') {
      newLost = value;
      setAlertOnLost(value);
      AppStore.setAlertOnLost(value);
    } else {
      newRestored = value;
      setAlertOnRestored(value);
      AppStore.setAlertOnRestored(value);
    }
    if (sentinelEnabled) {
      await WiFryBridge.updateMonitoringConfig({
        alertOnLost: newLost,
        alertOnRestored: newRestored,
        debounceMs: AppStore.getDebounceMs(),
      });
    }
  };

  /**
   * Safe execution of VPN Firewall rule sync with pre-VPN explanation popup
   */
  const executeFirewallSync = useCallback(async (packagesToSync: Set<string>) => {
    const list = Array.from(packagesToSync);
    AppStore.setBlockedPackages(list);

    if (list.length === 0) {
      await WiFryBridge.stopFirewall();
      setFirewallActive(false);
      return;
    }

    try {
      const status = await WiFryBridge.checkPermissionStatus();
      if (!status.vpnPrepared) {
        showAlert({
          title: 'Zero-Server Firewall Setup',
          message:
            'WiFry uses a 100% on-device VPN interface to filter app traffic locally. Zero traffic is sent to external servers, and your IP address is NOT changed.',
          icon: '🛡️',
          confirmText: 'Authorize VPN',
          cancelText: 'Cancel',
          onConfirm: async () => {
            try {
              await WiFryBridge.applyBlockRules(list);
              setFirewallActive(true);
            } catch {
              showAlert({
                title: 'VPN Permission Required',
                message: 'Please accept the Android system VPN prompt to enable per-app blocking.',
                icon: '⚠️',
                confirmText: 'Understood',
              });
              setFirewallActive(false);
            }
          },
          onCancel: () => setFirewallActive(false),
        });
      } else {
        await WiFryBridge.applyBlockRules(list);
        setFirewallActive(true);
      }
    } catch {
      showAlert({
        title: 'Firewall Error',
        message: 'Unable to start local VPN firewall.',
        icon: '⚠️',
        confirmText: 'OK',
      });
      setFirewallActive(false);
    }
  }, [showAlert]);

  /** Toggle Master Firewall VPN Tunnel ON/OFF */
  const toggleMasterFirewall = async (enable: boolean) => {
    if (enable) {
      if (blockedPackages.size === 0) {
        showAlert({
          title: 'No Apps Selected',
          message: 'Please select at least one app below to isolate with the firewall.',
          icon: 'ℹ️',
          confirmText: 'Got It',
        });
        setFirewallActive(false);
        return;
      }
      await executeFirewallSync(blockedPackages);
    } else {
      await WiFryBridge.stopFirewall();
      setFirewallActive(false);
    }
  };

  const toggleApp = useCallback(
    (packageName: string) => {
      setBlockedPackages(prev => {
        const next = new Set(prev);
        if (next.has(packageName)) next.delete(packageName);
        else next.add(packageName);
        executeFirewallSync(next);
        return next;
      });
    },
    [executeFirewallSync],
  );

  const toggleSanctuary = async (enable: boolean) => {
    setSanctuaryActive(enable);
    AppStore.setSanctuaryActive(enable);
    setBlockedPackages(prev => {
      const next = new Set(prev);
      apps.forEach(app => {
        if (app.isGame) {
          if (enable) next.add(app.packageName);
          else next.delete(app.packageName);
        }
      });
      executeFirewallSync(next);
      return next;
    });
  };

  /** Replace the blocklist in one go (Select all / All except / Clear). */
  const applyBulk = (next: Set<string>) => {
    // Game Sanctuary promises that every game is isolated — don't leave it on if that's no longer so.
    if (sanctuaryActive && apps.some(a => a.isGame && !next.has(a.packageName))) {
      setSanctuaryActive(false);
      AppStore.setSanctuaryActive(false);
    }
    setBlockedPackages(next);
    executeFirewallSync(next);
  };

  const confirmSelectAll = () => {
    const targets = picker.visibleApps;
    showAlert({
      title: `Isolate ${targets.length} app${targets.length !== 1 ? 's' : ''}?`,
      message:
        'They will lose internet access right away, including any messaging and email apps in the list. To keep some online, use "All except…" instead.',
      icon: '⛔',
      confirmText: 'Isolate',
      cancelText: 'Cancel',
      onConfirm: () => applyBulk(selectAll(blockedPackages, targets)),
    });
  };

  const confirmClear = () => {
    const targets = picker.visibleApps.filter(a => blockedPackages.has(a.packageName));
    showAlert({
      title: `Put ${targets.length} app${targets.length !== 1 ? 's' : ''} back online?`,
      message: 'They will be removed from your isolated apps.',
      icon: '✅',
      confirmText: 'Clear',
      cancelText: 'Cancel',
      onConfirm: () => applyBulk(deselectAll(blockedPackages, targets)),
    });
  };

  const applyExcept = () => {
    applyBulk(picker.previewExcept(blockedPackages));
    picker.close();
  };

  const gameCount = apps.filter(a => a.isGame).length;

  // ── FlatList helpers ────────────────────────────────────────────────────────

  const { exceptions, toggleException } = picker;
  const renderApp = useCallback(({ item }: { item: InstalledApp }) => (
    <AppListItem
      app={item}
      isBlocked={exceptions ? !exceptions.has(item.packageName) : blockedPackages.has(item.packageName)}
      onToggle={exceptions ? toggleException : toggleApp}
    />
  ), [blockedPackages, toggleApp, exceptions, toggleException]);

  const visibleBlockedCount = useMemo(
    () => picker.visibleApps.filter(a => blockedPackages.has(a.packageName)).length,
    [picker.visibleApps, blockedPackages],
  );

  const keyExtractor = useCallback((item: InstalledApp) => item.packageName, []);

  const toolbar = (
    <AppPickerToolbar
      picker={picker}
      totalCount={apps.length}
      visibleBlockedCount={visibleBlockedCount}
      onSelectAll={confirmSelectAll}
      onClear={confirmClear}
      onApplyExcept={applyExcept}
    />
  );

  const alarmBanner = (
    <>
      {/* ── Ringing Alarm Banner (mirrors the lock-screen overlay while the app is open) ── */}
      {alarm.ringing && (
        <View style={[styles.card, alarm.isLost ? styles.alarmCardLost : styles.alarmCardRestored]}>
          <Text style={[styles.alarmTitle, { color: alarm.isLost ? Colors.danger : Colors.success }]}>
            {alarm.isLost ? '📵' : '✅'}  {alarm.title ?? 'Network alarm'}
          </Text>
          <Text style={styles.alarmSub}>Alarm is ringing — silence it below</Text>
          <View style={styles.alarmActions}>
            <TouchableOpacity
              style={[styles.alarmBtn, { backgroundColor: alarm.isLost ? Colors.dangerDark : Colors.successDark }]}
              onPress={dismissAlarm}
              activeOpacity={0.8}
              accessibilityRole="button"
              accessibilityLabel="Dismiss alarm"
            >
              <Text style={styles.alarmBtnText}>🔕  DISMISS</Text>
            </TouchableOpacity>
            <TouchableOpacity
              style={[styles.alarmBtn, styles.alarmBtnSnooze]}
              onPress={snoozeAlarm}
              activeOpacity={0.8}
              accessibilityRole="button"
              accessibilityLabel="Snooze alarm for five minutes"
            >
              <Text style={styles.alarmBtnText}>💤  SNOOZE 5 MIN</Text>
            </TouchableOpacity>
          </View>
        </View>
      )}

    </>
  );

  const ListHeader = (
    <>
      {alarmBanner}

      {/* ── Master Firewall Tunnel Switch ── */}
      <View style={[styles.card, styles.masterTunnelCard, firewallActive && styles.masterTunnelCardActive]}>
        <View style={styles.cardTitleRow}>
          <View style={styles.flex}>
            <View style={styles.tunnelStatusRow}>
              <Text style={styles.masterTunnelTitle}>🛡️ Firewall Tunnel</Text>
              <View style={[styles.statusBadge, firewallActive ? styles.statusBadgeActive : styles.statusBadgeInactive]}>
                <Text style={[styles.statusBadgeText, firewallActive ? styles.statusBadgeTextActive : styles.statusBadgeTextInactive]}>
                  {firewallActive ? 'ACTIVE' : 'PAUSED'}
                </Text>
              </View>
            </View>
            <Text style={styles.masterTunnelSub}>
              {firewallActive
                ? `Zero-server VPN active • ${blockedPackages.size} app${blockedPackages.size !== 1 ? 's' : ''} blocked`
                : 'Tunnel paused — tap switch to activate firewall'}
            </Text>
          </View>
          <Switch
            value={firewallActive}
            onValueChange={toggleMasterFirewall}
            trackColor={{ false: Colors.border, true: Colors.primaryDark }}
            thumbColor={firewallActive ? Colors.primary : Colors.textMuted}
            accessibilityLabel="Firewall tunnel toggle"
            accessibilityRole="switch"
          />
        </View>
      </View>

      {/* ── Network Sentinel Card ── */}
      <View style={styles.card}>
        <View style={styles.cardTitleRow}>
          <Text style={styles.cardTitle}>📡  Network Sentinel</Text>
          <Switch
            value={sentinelEnabled}
            onValueChange={toggleSentinel}
            trackColor={{ false: Colors.border, true: Colors.primaryDark }}
            thumbColor={sentinelEnabled ? Colors.primary : Colors.textMuted}
            accessibilityLabel="Network sentinel toggle"
            accessibilityRole="switch"
          />
        </View>
        <Text style={styles.cardDesc}>
          Alarms when internet drops or restores — bypasses silent mode &amp; DND
        </Text>
        {sentinelEnabled && (
          <>
            <View style={styles.switchRow}>
              <Text style={styles.switchLabel}>🔴  Alarm on disconnect</Text>
              <Switch
                value={alertOnLost}
                onValueChange={v => updateSentinelAlert('lost', v)}
                trackColor={{ false: Colors.border, true: Colors.dangerDark }}
                thumbColor={alertOnLost ? Colors.danger : Colors.textMuted}
                accessibilityLabel="Alarm on disconnect"
              />
            </View>
            <View style={styles.switchRow}>
              <Text style={styles.switchLabel}>🟢  Alarm on reconnect</Text>
              <Switch
                value={alertOnRestored}
                onValueChange={v => updateSentinelAlert('restored', v)}
                trackColor={{ false: Colors.border, true: Colors.successDark }}
                thumbColor={alertOnRestored ? Colors.success : Colors.textMuted}
                accessibilityLabel="Alarm on reconnect"
              />
            </View>
          </>
        )}
        {sentinelEnabled && sentinelIssues.length > 0 && (
          <TouchableOpacity
            style={styles.issueRow}
            onPress={() => promptFixIssue(sentinelIssues[0])}
            activeOpacity={0.7}
            accessibilityRole="button"
            accessibilityLabel={`Alarm reliability issue: ${sentinelIssues[0].label}`}
          >
            <Text style={styles.issueText}>
              ⚠️  {sentinelIssues[0].label}
              {sentinelIssues.length > 1 ? `  (+${sentinelIssues.length - 1} more)` : ''}
            </Text>
            <Text style={styles.issueAction}>{sentinelIssues[0].fix ? 'FIX' : 'INFO'}</Text>
          </TouchableOpacity>
        )}
      </View>

      {/* ── Game Sanctuary Card ── */}
      <View style={[styles.card, styles.sanctuaryCard]}>
        <View style={styles.cardTitleRow}>
          <View>
            <Text style={styles.sanctuaryTitle}>🎮  Game Sanctuary</Text>
            <Text style={styles.sanctuarySub}>
              Auto-isolates {gameCount} game{gameCount !== 1 ? 's' : ''} — play ad-free
            </Text>
          </View>
          <Switch
            value={sanctuaryActive}
            onValueChange={toggleSanctuary}
            trackColor={{ false: Colors.border, true: '#7c3aed' }}
            thumbColor={sanctuaryActive ? Colors.game : Colors.textMuted}
            accessibilityLabel="Game sanctuary toggle"
            accessibilityRole="switch"
          />
        </View>
      </View>

      {/* ── Firewall Section Header ── */}
      <View style={styles.sectionHeader}>
        <Text style={styles.sectionTitle}>Per-App Firewall</Text>
        {blockedPackages.size > 0 && (
          <View style={styles.badge}>
            <Text style={styles.badgeText}>{blockedPackages.size} isolated</Text>
          </View>
        )}
      </View>

      {toolbar}
    </>
  );

  return (
    // Edge-to-edge windows are not resized for the keyboard, so make room for it here.
    <KeyboardAvoidingView
      behavior="padding"
      style={[styles.root, { paddingTop: Math.max(insets.top + 8, 44) }]}
    >
      {/* Header (hidden, not unmounted, so the pulse animation keeps running) */}
      <View style={[styles.header, picker.isOpen && styles.hidden]}>
        <View>
          <Text style={styles.headerTitle}>WiFry</Text>
          <Text style={styles.headerSub}>Network Guardian</Text>
        </View>
        <Animated.View
          style={[
            styles.sentinelDot,
            sentinelEnabled && styles.sentinelDotActive,
            { transform: [{ scale: sentinelEnabled ? pulseAnim : 1 }] },
          ]}
          accessibilityLabel={sentinelEnabled ? 'Sentinel active' : 'Sentinel inactive'}
        />
      </View>

      {picker.isOpen && toolbar}

      {isLoading ? (
        <ActivityIndicator size="large" color={Colors.primary} style={styles.loader} />
      ) : (
        <FlatList
          {...picker.listProps}
          renderItem={renderApp}
          keyExtractor={keyExtractor}
          ListHeaderComponent={picker.isOpen ? alarmBanner : ListHeader}
          showsVerticalScrollIndicator={false}
          initialNumToRender={15}
          maxToRenderPerBatch={10}
          windowSize={7}
          removeClippedSubviews
          refreshControl={
            <RefreshControl
              refreshing={refreshing}
              onRefresh={() => loadApps(true)}
              tintColor={Colors.primary}
            />
          }
          ListEmptyComponent={
            <Text style={styles.emptyText}>No apps found</Text>
          }
          contentContainerStyle={styles.listContent}
        />
      )}
    </KeyboardAvoidingView>
  );
};

const styles = StyleSheet.create({
  flex: {
    flex: 1,
  },
  root: {
    flex: 1,
    backgroundColor: Colors.bg,
    paddingHorizontal: Spacing.lg,
  },
  header: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: Spacing.xl,
  },
  headerTitle: {
    color: Colors.primary,
    fontSize: Typography.fontSizes['3xl'],
    fontWeight: Typography.fontWeights.extrabold,
    letterSpacing: -0.5,
  },
  headerSub: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.sm,
    marginTop: 2,
  },
  sentinelDot: {
    width: 14,
    height: 14,
    borderRadius: 7,
    backgroundColor: Colors.textDisabled,
  },
  sentinelDotActive: {
    backgroundColor: Colors.success,
    shadowColor: Colors.success,
    shadowRadius: 6,
    shadowOpacity: 0.8,
    elevation: 4,
  },
  card: {
    backgroundColor: Colors.bgCard,
    borderRadius: Radius.lg,
    padding: Spacing.lg,
    marginBottom: Spacing.md,
    borderWidth: 1,
    borderColor: Colors.border,
  },
  masterTunnelCard: {
    borderColor: Colors.border,
  },
  masterTunnelCardActive: {
    borderColor: Colors.primary,
    backgroundColor: 'rgba(0, 210, 255, 0.05)',
  },
  tunnelStatusRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  masterTunnelTitle: {
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes.lg,
    fontWeight: Typography.fontWeights.extrabold,
  },
  statusBadge: {
    paddingHorizontal: 8,
    paddingVertical: 2,
    borderRadius: Radius.full,
    borderWidth: 1,
  },
  statusBadgeActive: {
    backgroundColor: Colors.primaryGlow,
    borderColor: Colors.primary,
  },
  statusBadgeInactive: {
    backgroundColor: Colors.bgInput,
    borderColor: Colors.border,
  },
  statusBadgeText: {
    fontSize: 10,
    fontWeight: Typography.fontWeights.bold,
  },
  statusBadgeTextActive: {
    color: Colors.primary,
  },
  statusBadgeTextInactive: {
    color: Colors.textMuted,
  },
  masterTunnelSub: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.xs,
    marginTop: 4,
    paddingRight: 8,
  },
  sanctuaryCard: {
    borderColor: Colors.game,
    backgroundColor: Colors.gameBg,
  },
  cardTitleRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: Spacing.sm,
  },
  cardTitle: {
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes.lg,
    fontWeight: Typography.fontWeights.bold,
  },
  cardDesc: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.sm,
    marginBottom: Spacing.sm,
    lineHeight: 18,
  },
  switchRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    paddingVertical: 6,
  },
  switchLabel: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.base,
  },
  sanctuaryTitle: {
    color: Colors.game,
    fontSize: Typography.fontSizes.lg,
    fontWeight: Typography.fontWeights.bold,
  },
  sanctuarySub: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.sm,
    marginTop: 2,
  },
  sectionHeader: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: Spacing.sm,
    marginTop: Spacing.sm,
  },
  sectionTitle: {
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes.xl,
    fontWeight: Typography.fontWeights.bold,
  },
  badge: {
    backgroundColor: Colors.dangerBg,
    borderRadius: Radius.full,
    paddingHorizontal: 10,
    paddingVertical: 3,
    borderWidth: 1,
    borderColor: Colors.danger,
  },
  badgeText: {
    color: Colors.danger,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.bold,
  },
  hidden: {
    display: 'none',
  },
  loader: {
    marginTop: 60,
  },
  emptyText: {
    color: Colors.textMuted,
    textAlign: 'center',
    marginTop: 40,
    fontSize: Typography.fontSizes.base,
  },
  listContent: {
    paddingBottom: 100,
  },
  issueRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginTop: Spacing.sm,
    paddingVertical: 8,
    paddingHorizontal: 12,
    borderRadius: Radius.md,
    backgroundColor: Colors.warningBg,
    borderWidth: 1,
    borderColor: Colors.warning,
  },
  issueText: {
    flex: 1,
    color: Colors.warning,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.semibold,
    paddingRight: 8,
  },
  issueAction: {
    color: Colors.warning,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.extrabold,
    letterSpacing: 1,
  },
  alarmCardLost: {
    borderColor: Colors.danger,
    backgroundColor: Colors.dangerBg,
  },
  alarmCardRestored: {
    borderColor: Colors.success,
    backgroundColor: Colors.successBg,
  },
  alarmTitle: {
    fontSize: Typography.fontSizes.lg,
    fontWeight: Typography.fontWeights.extrabold,
  },
  alarmSub: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.sm,
    marginTop: 4,
    marginBottom: Spacing.md,
  },
  alarmActions: {
    flexDirection: 'row',
    gap: 10,
  },
  alarmBtn: {
    flex: 1,
    paddingVertical: 12,
    borderRadius: Radius.md,
    alignItems: 'center',
  },
  alarmBtnSnooze: {
    backgroundColor: Colors.textDisabled,
  },
  alarmBtnText: {
    color: '#ffffff',
    fontWeight: Typography.fontWeights.bold,
    fontSize: Typography.fontSizes.sm,
  },
});
