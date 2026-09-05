import React, { useEffect, useState } from 'react';
import { PermissionsAndroid, Platform, View, ActivityIndicator } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { AppNavigator } from './src/navigation/AppNavigator';
import { preloadStore } from './src/store/appStore';
import { Colors } from './src/styles/theme';
import { AlertProvider, useAlert } from './src/components/AlertProvider';
import { ErrorBoundary } from './src/components/ErrorBoundary';
import { WiFryBridge } from './src/native/WiFryBridge';

/**
 * Permission setup — runs after the AlertProvider is mounted so it can use useAlert().
 */
const PermissionSetup: React.FC<{ onReady: () => void }> = ({ onReady }) => {
  const { showAlert } = useAlert();

  useEffect(() => {
    const init = async () => {
      await preloadStore();
      await requestPermissions();
      onReady();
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
          showAlert({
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
        showAlert({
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

  return null;
};

/**
 * WiFry — Root Application Component
 * Preloads persistent store, inspects & requests runtime permissions, then renders the app.
 */
export default function App() {
  const [ready, setReady] = useState(false);

  if (!ready) {
    return (
      <SafeAreaProvider>
        <View style={{ flex: 1, backgroundColor: Colors.bg, justifyContent: 'center', alignItems: 'center' }}>
          <ActivityIndicator size="large" color={Colors.primary} />
          {/* AlertProvider mounted here so permission alerts work during init */}
          <AlertProvider>
            <PermissionSetup onReady={() => setReady(true)} />
          </AlertProvider>
        </View>
      </SafeAreaProvider>
    );
  }

  return (
    <ErrorBoundary>
      <SafeAreaProvider>
        <AlertProvider>
          <AppNavigator />
        </AlertProvider>
      </SafeAreaProvider>
    </ErrorBoundary>
  );
}
