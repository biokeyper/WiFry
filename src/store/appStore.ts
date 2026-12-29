/**
 * WiFry App Store — Persistent state via AsyncStorage.
 * Uses a synchronous in-memory cache so reads are instant after first load,
 * with async writes to AsyncStorage for durability across app restarts.
 * Can be migrated to react-native-mmkv after native gradle/pod linking.
 */
import AsyncStorage from '@react-native-async-storage/async-storage';

// ─── Types ────────────────────────────────────────────────────────────────────

export interface FocusProfile {
  id: string;
  name: string;
  blockedPackages: string[];
  startHour: number;   // 0–23
  startMinute: number;
  endHour: number;
  endMinute: number;
  activeDays: number[]; // 0=Sun, 1=Mon ... 6=Sat
  enabled: boolean;
}

// ─── In-memory cache (populated from AsyncStorage on first access) ─────────

const cache: Record<string, string> = {};

const KEYS = {
  blockedPackages: 'wifry:blockedPackages',
  alertOnLost: 'wifry:alertOnLost',
  alertOnRestored: 'wifry:alertOnRestored',
  debounceMs: 'wifry:debounceMs',
  soundLostUri: 'wifry:soundLostUri',
  soundRestoredUri: 'wifry:soundRestoredUri',
  sentinelEnabled: 'wifry:sentinelEnabled',
  sanctuaryActive: 'wifry:sanctuaryActive',
  showSystemApps: 'wifry:showSystemApps',
  focusProfiles: 'wifry:focusProfiles',
};

// ─── Helpers ──────────────────────────────────────────────────────────────────

const persist = (key: string, value: string) => {
  cache[key] = value;
  AsyncStorage.setItem(key, value).catch(() => {});
};

const getCached = (key: string, fallback: string): string =>
  cache[key] !== undefined ? cache[key] : fallback;

const getBoolean = (key: string, fallback: boolean): boolean => {
  const v = getCached(key, '');
  if (v === '') return fallback;
  return v === 'true';
};

const getNumber = (key: string, fallback: number): number => {
  const v = getCached(key, '');
  if (v === '') return fallback;
  const n = parseFloat(v);
  return isNaN(n) ? fallback : n;
};

const getJSON = <T>(key: string, fallback: T): T => {
  const v = getCached(key, '');
  if (!v) return fallback;
  try { return JSON.parse(v) as T; } catch { return fallback; }
};

/**
 * Preload all keys from AsyncStorage into the in-memory cache.
 * Call this once at app startup (e.g. in App.tsx) for instant synchronous reads.
 */
export const preloadStore = async (): Promise<void> => {
  try {
    const records = await AsyncStorage.getMany(Object.values(KEYS));
    if (records) {
      for (const [key, value] of Object.entries(records)) {
        if (value !== null) cache[key] = value;
      }
    }
  } catch (e) {
    console.warn('preloadStore error:', e);
  }
};



// ─── Store API ────────────────────────────────────────────────────────────────

export const AppStore = {
  // Firewall
  getBlockedPackages: (): string[] => getJSON<string[]>(KEYS.blockedPackages, []),
  setBlockedPackages: (pkgs: string[]) => persist(KEYS.blockedPackages, JSON.stringify(pkgs)),

  // Sentinel config
  getAlertOnLost: (): boolean => getBoolean(KEYS.alertOnLost, true),
  setAlertOnLost: (v: boolean) => persist(KEYS.alertOnLost, String(v)),

  getAlertOnRestored: (): boolean => getBoolean(KEYS.alertOnRestored, true),
  setAlertOnRestored: (v: boolean) => persist(KEYS.alertOnRestored, String(v)),

  getDebounceMs: (): number => getNumber(KEYS.debounceMs, 3500),
  setDebounceMs: (ms: number) => persist(KEYS.debounceMs, String(ms)),

  getSoundLostUri: (): string | null => getCached(KEYS.soundLostUri, '') || null,
  setSoundLostUri: (uri: string | null) => persist(KEYS.soundLostUri, uri ?? ''),

  getSoundRestoredUri: (): string | null => getCached(KEYS.soundRestoredUri, '') || null,
  setSoundRestoredUri: (uri: string | null) => persist(KEYS.soundRestoredUri, uri ?? ''),

  getSentinelEnabled: (): boolean => getBoolean(KEYS.sentinelEnabled, true),
  setSentinelEnabled: (v: boolean) => persist(KEYS.sentinelEnabled, String(v)),

  getSanctuaryActive: (): boolean => getBoolean(KEYS.sanctuaryActive, false),
  setSanctuaryActive: (v: boolean) => persist(KEYS.sanctuaryActive, String(v)),

  getShowSystemApps: (): boolean => getBoolean(KEYS.showSystemApps, false),
  setShowSystemApps: (v: boolean) => persist(KEYS.showSystemApps, String(v)),

  getFocusProfiles: (): FocusProfile[] => getJSON<FocusProfile[]>(KEYS.focusProfiles, []),
  setFocusProfiles: (profiles: FocusProfile[]) => persist(KEYS.focusProfiles, JSON.stringify(profiles)),
};
