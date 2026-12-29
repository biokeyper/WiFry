import React from 'react';
import { PermissionsAndroid, Platform, Text } from 'react-native';
import ReactTestRenderer from 'react-test-renderer';

jest.mock('@react-native-async-storage/async-storage', () => ({
  getMany: jest.fn().mockResolvedValue({}),
  getItem: jest.fn().mockResolvedValue(null),
  setItem: jest.fn().mockResolvedValue(undefined),
  removeItem: jest.fn().mockResolvedValue(undefined),
}));

// The real SafeAreaProvider renders nothing until the device reports its insets, which never
// happens in Jest. Without this mock the app's startup code would not run at all.
jest.mock('react-native-safe-area-context', () =>
  require('react-native-safe-area-context/jest/mock').default,
);

jest.mock('../src/native/WiFryBridge', () => ({
  WiFryBridge: {
    checkPermissionStatus: jest.fn().mockResolvedValue({
      postNotifications: true,
      vpnPrepared: true,
      ignoringBatteryOptimizations: true,
      canScheduleExactAlarms: true,
      canDrawOverlays: true,
      canUseFullScreenIntent: true,
      alarmVolumeMuted: false,
      dndAccess: true,
    }),
    getInstalledApps: jest.fn().mockResolvedValue([]),
    startMonitoring: jest.fn().mockResolvedValue(true),
    stopMonitoring: jest.fn().mockResolvedValue(true),
    applyBlockRules: jest.fn().mockResolvedValue(true),
    stopFirewall: jest.fn().mockResolvedValue(true),
    syncFirewall: jest.fn().mockResolvedValue(true),
    getFirewallStatus: jest.fn().mockResolvedValue({
      running: false,
      manualEnabled: false,
      activePackages: [],
      manualPackages: [],
      vpnPrepared: true,
    }),
    getMonitorStatus: jest.fn().mockResolvedValue({
      running: false,
      alarmRinging: false,
      alarmTitle: null,
      alarmIsLost: false,
    }),
    dismissAlarm: jest.fn().mockResolvedValue(true),
    snoozeAlarm: jest.fn().mockResolvedValue(true),
  },
  onConnectionChange: jest.fn().mockReturnValue(() => {}),
  onAlarmStateChange: jest.fn().mockReturnValue(() => {}),
  onFirewallStateChange: jest.fn().mockReturnValue(() => {}),
}));

import App from '../App';
import { WiFryBridge } from '../src/native/WiFryBridge';

// The first render loads the whole app, which is slow on a busy machine.
jest.setTimeout(30000);

const ALARM_ALERT = 'Alarm & Schedule Permission';
const checkPermissionStatus = WiFryBridge.checkPermissionStatus as jest.Mock;

let app: ReactTestRenderer.ReactTestRenderer;
let requestPermission: jest.SpyInstance;

const wait = (ms: number) => new Promise<void>(resolve => setTimeout(() => resolve(), ms));

/**
 * Starts the app as on Android 14 and waits for startup to settle. React only re-renders
 * between act() calls, so this uses many short ones to let renders interleave with startup.
 */
const startApp = async () => {
  await ReactTestRenderer.act(async () => {
    app = ReactTestRenderer.create(<App />);
  });
  for (let i = 0; i < 20; i++) {
    await ReactTestRenderer.act(() => wait(10));
  }
};

const visibleTexts = () =>
  app.root.findAllByType(Text).map(node => [node.props.children].flat().join(''));

beforeEach(() => {
  jest.replaceProperty(Platform, 'OS', 'android');
  jest.spyOn(Platform, 'Version', 'get').mockReturnValue(34);
  requestPermission = jest
    .spyOn(PermissionsAndroid, 'request')
    .mockResolvedValue(PermissionsAndroid.RESULTS.GRANTED);
  checkPermissionStatus.mockClear();
});

afterEach(async () => {
  await ReactTestRenderer.act(async () => app.unmount());
  jest.restoreAllMocks();
});

test('opens the dashboard without alerts when permissions are granted', async () => {
  await startApp();

  expect(visibleTexts()).toContain('Per-App Firewall');
  expect(visibleTexts()).not.toContain(ALARM_ALERT);
});

test('asks for missing permissions once and still opens the dashboard', async () => {
  requestPermission.mockResolvedValue(PermissionsAndroid.RESULTS.DENIED);
  const status = { ...(await checkPermissionStatus()), canScheduleExactAlarms: false };
  // Take a moment, as the native call does, so the first alert renders while setup is running.
  checkPermissionStatus.mockImplementationOnce(() => wait(50).then(() => status));

  await startApp();

  expect(requestPermission).toHaveBeenCalledTimes(1);
  expect(requestPermission).toHaveBeenCalledWith(
    PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS,
  );
  expect(visibleTexts()).toContain(ALARM_ALERT);
  expect(visibleTexts()).toContain('Per-App Firewall');
});
