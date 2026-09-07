import React from 'react';
import ReactTestRenderer from 'react-test-renderer';

jest.mock('@react-native-async-storage/async-storage', () => ({
  getMany: jest.fn().mockResolvedValue({}),
  getItem: jest.fn().mockResolvedValue(null),
  setItem: jest.fn().mockResolvedValue(undefined),
  removeItem: jest.fn().mockResolvedValue(undefined),
}));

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

test('renders correctly', async () => {
  await ReactTestRenderer.act(async () => {
    ReactTestRenderer.create(<App />);
  });
});

