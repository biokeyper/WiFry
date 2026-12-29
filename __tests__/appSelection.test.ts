import { InstalledApp } from '../src/native/WiFryBridge';
import {
  deselectAll,
  filterApps,
  selectAll,
  selectAllExcept,
  toggled,
} from '../src/utils/appSelection';

const app = (packageName: string, appName: string): InstalledApp => ({
  packageName,
  appName,
  isSystemApp: false,
  isGame: false,
  iconBase64: '',
});

const apps = [app('com.a', 'Alpha'), app('com.b', 'Beta'), app('org.c', 'Gamma')];
const sorted = (s: Set<string>) => Array.from(s).sort();

test('filterApps matches name or package, ignoring case and surrounding spaces', () => {
  expect(filterApps(apps, ' ALPHA ').map(a => a.packageName)).toEqual(['com.a']);
  expect(filterApps(apps, 'com.').map(a => a.packageName)).toEqual(['com.a', 'com.b']);
  expect(filterApps(apps, '  ')).toBe(apps);
});

test('selectAll and deselectAll only touch the given apps', () => {
  const blocked = new Set(['sys.hidden', 'com.a']);
  expect(sorted(selectAll(blocked, apps.slice(0, 2)))).toEqual(['com.a', 'com.b', 'sys.hidden']);
  expect(sorted(deselectAll(blocked, apps))).toEqual(['sys.hidden']);
  expect(sorted(blocked)).toEqual(['com.a', 'sys.hidden']);
});

test('selectAllExcept unblocks exceptions and leaves unlisted packages alone', () => {
  const next = selectAllExcept(['sys.hidden', 'com.b'], apps, new Set(['com.b']));
  expect(sorted(next)).toEqual(['com.a', 'org.c', 'sys.hidden']);
});

test('toggled flips membership without mutating the input', () => {
  const set = new Set(['x']);
  expect(sorted(toggled(set, 'x'))).toEqual([]);
  expect(sorted(toggled(set, 'y'))).toEqual(['x', 'y']);
  expect(sorted(set)).toEqual(['x']);
});
