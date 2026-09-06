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
    }),
    getInstalledApps: jest.fn().mockResolvedValue([]),
    startMonitoring: jest.fn().mockResolvedValue(true),
    stopMonitoring: jest.fn().mockResolvedValue(true),
    applyBlockRules: jest.fn().mockResolvedValue(true),
    stopFirewall: jest.fn().mockResolvedValue(true),
  },
  onConnectionChange: jest.fn().mockReturnValue(() => {}),
}));

import App from '../App';

test('renders correctly', async () => {
  await ReactTestRenderer.act(async () => {
    ReactTestRenderer.create(<App />);
  });
});

