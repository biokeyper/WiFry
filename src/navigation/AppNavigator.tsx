import React from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { DashboardScreen } from '../screens/DashboardScreen';
import { FocusProfilesScreen } from '../screens/FocusProfilesScreen';
import { SettingsScreen } from '../screens/SettingsScreen';
import { Colors, Typography } from '../styles/theme';

type Tab = 'dashboard' | 'focus' | 'settings';

interface TabDef {
  key: Tab;
  label: string;
  icon: string;
}

const TABS: TabDef[] = [
  { key: 'dashboard', label: 'Dashboard', icon: '🛡️' },
  { key: 'focus', label: 'Focus', icon: '🎯' },
  { key: 'settings', label: 'Settings', icon: '⚙️' },
];

export const AppNavigator: React.FC = () => {
  const [activeTab, setActiveTab] = React.useState<Tab>('dashboard');
  const insets = useSafeAreaInsets();

  return (
    <View style={styles.root}>
      {/*
       * All three screens are permanently mounted — screens are shown/hidden with
       * display style rather than unmounting. This preserves scroll position, loaded
       * app lists, and any other screen state across tab switches.
       */}
      <View style={[styles.screenArea, activeTab === 'dashboard' ? styles.screenVisible : styles.screenHidden]}>
        <DashboardScreen isActive={activeTab === 'dashboard'} />
      </View>
      <View style={[styles.screenArea, activeTab === 'focus' ? styles.screenVisible : styles.screenHidden]}>
        <FocusProfilesScreen />
      </View>
      <View style={[styles.screenArea, activeTab === 'settings' ? styles.screenVisible : styles.screenHidden]}>
        <SettingsScreen />
      </View>

      {/* Bottom Tab Bar */}
      <View style={[styles.tabBar, { paddingBottom: Math.max(insets.bottom, 12) }]}>
        {TABS.map(tab => {
          const active = activeTab === tab.key;
          return (
            <TouchableOpacity
              key={tab.key}
              style={[styles.tab, active && styles.tabActive]}
              onPress={() => setActiveTab(tab.key)}
              activeOpacity={0.7}
              accessibilityRole="tab"
              accessibilityLabel={tab.label}
              accessibilityState={{ selected: active }}
            >
              <Text style={styles.tabIcon} accessibilityElementsHidden>{tab.icon}</Text>
              <Text style={[styles.tabLabel, active && styles.tabLabelActive]}>
                {tab.label}
              </Text>
              {active && <View style={styles.activeIndicator} />}
            </TouchableOpacity>
          );
        })}
      </View>
    </View>
  );
};

const styles = StyleSheet.create({
  root: {
    flex: 1,
    backgroundColor: Colors.bg,
  },
  screenArea: {
    flex: 1,
  },
  screenVisible: {
    display: 'flex',
  },
  screenHidden: {
    display: 'none',
  },
  tabBar: {
    flexDirection: 'row',
    backgroundColor: Colors.bgCard,
    borderTopWidth: 1,
    borderTopColor: Colors.border,
    paddingBottom: 8,
    paddingTop: 8,
  },
  tab: {
    flex: 1,
    alignItems: 'center',
    paddingVertical: 6,
    position: 'relative',
  },
  tabActive: {},
  tabIcon: {
    fontSize: 22,
    marginBottom: 3,
  },
  tabLabel: {
    color: Colors.textMuted,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.medium,
  },
  tabLabelActive: {
    color: Colors.primary,
    fontWeight: Typography.fontWeights.bold,
  },
  activeIndicator: {
    position: 'absolute',
    top: 0,
    width: 32,
    height: 2,
    borderRadius: 1,
    backgroundColor: Colors.primary,
  },
});
