import React, { useCallback, useEffect, useState } from 'react';
import { ActivityIndicator, PermissionsAndroid, Platform, StyleSheet, View } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { AppNavigator } from './src/navigation/AppNavigator';
import { preloadStore } from './src/store/appStore';
import { Colors } from './src/styles/theme';
import { AlertProvider, useAlert } from './src/components/AlertProvider';
import { ErrorBoundary } from './src/components/ErrorBoundary';
import { WiFryBridge } from './src/native/WiFryBridge';

type ShowAlert = ReturnType<typeof useAlert>['showAlert'];

/** Asks for the permissions WiFry needs, explaining any that are still missing. */
const requestPermissions = async (showAlert: ShowAlert) => {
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

/**
 * Permission setup — runs after the AlertProvider is mounted so it can use useAlert().
 */
const PermissionSetup: React.FC<{ onReady: () => void }> = ({ onReady }) => {
  const { showAlert } = useAlert();

  useEffect(() => {
    let isMounted = true;
    const init = async () => {
      try {
        await preloadStore();
        await requestPermissions(showAlert);
      } catch (e) {
        console.warn('Initialization error:', e);
      } finally {
        if (isMounted) {
          onReady();
        }
      }
    };
    init();
    return () => {
      isMounted = false;
    };
  }, [onReady, showAlert]);

  return null;
};

/**
 * WiFry — Root Application Component
 * Preloads persistent store, inspects & requests runtime permissions, then renders the app.
 */
export default function App() {
  const [ready, setReady] = useState(false);
  const handleReady = useCallback(() => setReady(true), []);

  return (
    <ErrorBoundary>
      <SafeAreaProvider>
        <AlertProvider>
          {!ready ? (
            <View style={styles.loading}>
              <ActivityIndicator size="large" color={Colors.primary} />
              <PermissionSetup onReady={handleReady} />
            </View>
          ) : (
            <AppNavigator />
          )}
        </AlertProvider>
      </SafeAreaProvider>
    </ErrorBoundary>
  );
}

const styles = StyleSheet.create({
  loading: {
    flex: 1,
    backgroundColor: Colors.bg,
    justifyContent: 'center',
    alignItems: 'center',
  },
});
