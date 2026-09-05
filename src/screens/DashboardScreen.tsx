import React, { useState, useEffect, useCallback, useRef } from 'react';
import {
  View,
  Text,
  Switch,
  TextInput,
  TouchableOpacity,
  StyleSheet,
  ActivityIndicator,
  StatusBar,
  Animated,
  FlatList,
  RefreshControl,
  Platform,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { WiFryBridge, InstalledApp, onConnectionChange } from '../native/WiFryBridge';
import { AppStore } from '../store/appStore';
import { Colors, Typography, Spacing, Radius } from '../styles/theme';
import AppListItem from '../components/AppListItem';
import { useAlert } from '../components/AlertProvider';

export const DashboardScreen: React.FC = () => {
  const insets = useSafeAreaInsets();
  const { showAlert } = useAlert();

  // App inventory
  const [apps, setApps] = useState<InstalledApp[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [search, setSearch] = useState('');

  // Firewall state
  const [blockedPackages, setBlockedPackages] = useState<Set<string>>(
    () => new Set(AppStore.getBlockedPackages()),
  );
  const [firewallActive, setFirewallActive] = useState(
    () => AppStore.getBlockedPackages().length > 0,
  );
  const [sanctuaryActive, setSanctuaryActive] = useState(
    () => AppStore.getSanctuaryActive(),
  );

  // Sentinel state
  const [alertOnLost, setAlertOnLost] = useState(() => AppStore.getAlertOnLost());
  const [alertOnRestored, setAlertOnRestored] = useState(() => AppStore.getAlertOnRestored());
  const [sentinelEnabled, setSentinelEnabled] = useState(() => AppStore.getSentinelEnabled());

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

    // Subscribe to native→JS connection events for real-time status updates
    const unsubLost = onConnectionChange('onConnectionLost', () => {
      setSentinelEnabled(true); // Ensure UI stays in sync
    });
    const unsubRestored = onConnectionChange('onConnectionRestored', () => {
      setSentinelEnabled(true);
    });

    return () => {
      unsubLost();
      unsubRestored();
    };
  }, []);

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
    } else {
      await WiFryBridge.stopMonitoring();
    }
  };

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
  const executeFirewallSync = async (packagesToSync: Set<string>) => {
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
  };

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
    [],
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

  const filteredApps = apps.filter(a =>
    a.appName.toLowerCase().includes(search.toLowerCase()) ||
    a.packageName.toLowerCase().includes(search.toLowerCase()),
  );

  const gameCount = apps.filter(a => a.isGame).length;

  // ── FlatList helpers ────────────────────────────────────────────────────────

  const renderApp = useCallback(({ item }: { item: InstalledApp }) => (
    <AppListItem
      app={item}
      isBlocked={blockedPackages.has(item.packageName)}
      onToggle={toggleApp}
    />
  ), [blockedPackages, toggleApp]);

  const keyExtractor = useCallback((item: InstalledApp) => item.packageName, []);

  const ListHeader = (
    <>
      {/* ── Master Firewall Tunnel Switch ── */}
      <View style={[styles.card, styles.masterTunnelCard, firewallActive && styles.masterTunnelCardActive]}>
        <View style={styles.cardTitleRow}>
          <View style={{ flex: 1 }}>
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

      {/* ── Search Bar ── */}
      <TextInput
        style={styles.searchBar}
        placeholder="Search apps…"
        placeholderTextColor={Colors.textMuted}
        value={search}
        onChangeText={setSearch}
        clearButtonMode="while-editing"
        accessibilityLabel="Search apps"
        accessibilityHint="Filter the app list below"
      />
    </>
  );

  return (
    <View style={[styles.root, { paddingTop: Math.max(insets.top + 8, 44) }]}>
      {/* Header */}
      <View style={styles.header}>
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

      {isLoading ? (
        <ActivityIndicator size="large" color={Colors.primary} style={styles.loader} />
      ) : (
        <FlatList
          data={filteredApps}
          renderItem={renderApp}
          keyExtractor={keyExtractor}
          ListHeaderComponent={ListHeader}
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
    </View>
  );
};

const styles = StyleSheet.create({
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
  searchBar: {
    backgroundColor: Colors.bgInput,
    color: Colors.textPrimary,
    borderRadius: Radius.md,
    paddingHorizontal: Spacing.lg,
    paddingVertical: 12,
    fontSize: Typography.fontSizes.base,
    borderWidth: 1,
    borderColor: Colors.border,
    marginBottom: Spacing.sm,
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
});
