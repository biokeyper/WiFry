import React from 'react';
import { Text, TextInput } from 'react-native';
import ReactTestRenderer, { act } from 'react-test-renderer';

jest.mock('@react-native-async-storage/async-storage', () => ({
  getMany: jest.fn().mockResolvedValue({}),
  setItem: jest.fn().mockResolvedValue(undefined),
}));

jest.mock('react-native-safe-area-context', () =>
  require('react-native-safe-area-context/jest/mock').default,
);

jest.mock('../src/native/WiFryBridge', () => {
  const app = (packageName: string, appName: string, isGame = false) => ({
    packageName, appName, isGame, isSystemApp: false, iconBase64: '',
  });
  return {
    WiFryBridge: {
      checkPermissionStatus: jest.fn().mockResolvedValue({
        postNotifications: true, vpnPrepared: true, ignoringBatteryOptimizations: true,
        canScheduleExactAlarms: true, canDrawOverlays: true, canUseFullScreenIntent: true,
        alarmVolumeMuted: false, dndAccess: true,
      }),
      getInstalledApps: jest.fn().mockResolvedValue([
        app('com.chat', 'Chat'), app('com.mail', 'Mail'), app('com.race', 'Racer', true),
      ]),
      startMonitoring: jest.fn().mockResolvedValue(true),
      applyBlockRules: jest.fn().mockResolvedValue(true),
      stopFirewall: jest.fn().mockResolvedValue(true),
      syncFirewall: jest.fn().mockResolvedValue(true),
      getFirewallStatus: jest.fn().mockResolvedValue({ running: false, manualEnabled: false }),
      getMonitorStatus: jest.fn().mockResolvedValue({ alarmRinging: false, alarmTitle: null, alarmIsLost: false }),
    },
    onAlarmStateChange: jest.fn().mockReturnValue(() => {}),
    onFirewallStateChange: jest.fn().mockReturnValue(() => {}),
  };
});

import { DashboardScreen } from '../src/screens/DashboardScreen';
import { AlertProvider } from '../src/components/AlertProvider';
import { WiFryBridge } from '../src/native/WiFryBridge';
import { AppStore } from '../src/store/appStore';

// The first render loads most of React Native, which can be slow on a busy machine.
jest.setTimeout(30000);

const applyBlockRules = WiFryBridge.applyBlockRules as jest.Mock;
let root: ReactTestRenderer.ReactTestRenderer;

const texts = () =>
  root.root.findAllByType(Text).map(t => [t.props.children].flat(9).join(''));

/** Press the innermost pressable around the text (or the one with that accessibility label). */
const press = async (label: string) => {
  let node: ReactTestRenderer.ReactTestInstance | null =
    root.root.findAll(n => n.props.accessibilityLabel === label && n.props.onPress)[0] ??
    root.root.findAllByType(Text).find(t => [t.props.children].flat(9).join('') === label) ??
    null;
  while (node && !node.props.onPress) node = node.parent;
  if (!node) throw new Error(`Nothing to press for "${label}" in ${texts().join(' | ')}`);
  await act(async () => node!.props.onPress());
};
const toggleRow = async (index: number) => {
  const buttons = root.root.findAllByType(Text).filter(t => /ON$|OFF$/.test(String(t.props.children)));
  let node: ReactTestRenderer.ReactTestInstance | null = buttons[index];
  while (node && !node.props.onPress) node = node.parent;
  await act(async () => node!.props.onPress());
};

beforeEach(async () => {
  jest.useFakeTimers();
  applyBlockRules.mockClear();
  AppStore.setBlockedPackages([]);
  AppStore.setSanctuaryActive(false);
  await act(async () => {
    root = ReactTestRenderer.create(
      <AlertProvider><DashboardScreen isActive /></AlertProvider>,
    );
  });
});
afterEach(async () => {
  await act(async () => root.unmount());
  jest.useRealTimers();
});

test('opening search hides the cards; select acts on the results only', async () => {
  await press('Search apps');
  expect(texts()).not.toContain('🛡️ Firewall Tunnel');
  await act(async () => root.root.findByType(TextInput).props.onChangeText('mail'));
  await press('Select 1 found');
  expect(applyBlockRules).not.toHaveBeenCalled();
  await press('Isolate');
  expect(applyBlockRules).toHaveBeenCalledWith(['com.mail']);
  await press('Done');
  expect(texts()).toContain('🛡️ Firewall Tunnel');
});

test('all except applies once, on confirm, and drops a sanctuary that no longer holds', async () => {
  AppStore.setSanctuaryActive(true);
  await act(async () => root.unmount());
  await act(async () => {
    root = ReactTestRenderer.create(
      <AlertProvider><DashboardScreen isActive /></AlertProvider>,
    );
  });
  await press('All except…');
  await toggleRow(2);
  expect(applyBlockRules).not.toHaveBeenCalled();
  await press('Isolate 2, keep 1 online');
  expect(applyBlockRules).toHaveBeenCalledTimes(1);
  expect(applyBlockRules).toHaveBeenCalledWith(['com.chat', 'com.mail']);
  expect(AppStore.getSanctuaryActive()).toBe(false);
});

test('cancelling all except changes nothing', async () => {
  await press('All except…');
  await toggleRow(0);
  await press('Cancel');
  expect(applyBlockRules).not.toHaveBeenCalled();
  expect(AppStore.getBlockedPackages()).toEqual([]);
});
