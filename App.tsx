import React, { useEffect, useState } from 'react';
import { PermissionsAndroid, Platform, View, ActivityIndicator } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { AppNavigator } from './src/navigation/AppNavigator';
import { preloadStore } from './src/store/appStore';
import { Colors } from './src/styles/theme';
import { ThemedAlertModal, AlertConfig } from './src/components/ThemedAlert';
import { WiFryBridge } from './src/native/WiFryBridge';

/**
 * WiFry — Root Application Component
 * Preloads persistent store, inspects & requests runtime permissions, then renders the app.
 */
export default function App() {
  const [ready, setReady] = useState(false);
  const [alertConfig, setAlertConfig] = useState<AlertConfig>({
    visible: false,
    title: '',
    message: '',
  });

  useEffect(() => {
    const init = async () => {
      // Preload AsyncStorage cache so all store reads are synchronous
      await preloadStore();
      await requestPermissions();
      setReady(true);
    };
    init();
  }, []);

  const requestPermissions = async () => {
    if (Platform.OS !== 'android') return;
    try {
      // 1. Notification Permission (Android 13+ / API 33+)
      if (Platform.Version >= 33) {
        const granted = await PermissionsAndroid.request(
          PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS,
        );
        if (granted !== PermissionsAndroid.RESULTS.GRANTED) {
          setAlertConfig({
            visible: true,
            title: 'Notification Permission',
            message:
              'WiFry requires notification permissions to display active Firewall status and Network Sentinel connectivity alerts.',
            icon: '🔔',
            confirmText: 'Open Settings',
            cancelText: 'Later',
            onConfirm: () => WiFryBridge.openAppSettings(),
          });
          return;
        }
      }

      // 2. Inspect full permission status matrix via native bridge
      const status = await WiFryBridge.checkPermissionStatus();

      // Exact Alarm Permission check on Android 12+ (API 31+)
      if (!status.canScheduleExactAlarms) {
        setAlertConfig({
          visible: true,
          title: 'Alarm & Schedule Permission',
          message:
            'To trigger network connection loss alarms accurately in deep sleep, WiFry needs permission to schedule exact alarms.',
          icon: '⏰',
          confirmText: 'Grant Permission',
          cancelText: 'Later',
          onConfirm: () => WiFryBridge.requestExactAlarmPermission(),
        });
      }
    } catch (e) {
      console.warn('Permission check error:', e);
    }
  };

  if (!ready) {
    return (
      <View style={{ flex: 1, backgroundColor: Colors.bg, justifyContent: 'center', alignItems: 'center' }}>
        <ActivityIndicator size="large" color={Colors.primary} />
      </View>
    );
  }

  return (
    <SafeAreaProvider>
      <AppNavigator />
      <ThemedAlertModal
        config={alertConfig}
        onClose={() => setAlertConfig(prev => ({ ...prev, visible: false }))}
      />
    </SafeAreaProvider>
  );
}
