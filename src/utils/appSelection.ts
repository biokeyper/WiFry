import { InstalledApp } from '../native/WiFryBridge';

/** Case-insensitive match on app name or package name. A blank query matches everything. */
export const filterApps = (apps: InstalledApp[], query: string): InstalledApp[] => {
  const q = query.trim().toLowerCase();
  if (!q) return apps;
  return apps.filter(
    a => a.appName.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q),
  );
};

/** `blocked` plus every app in `apps`. */
export const selectAll = (blocked: Iterable<string>, apps: InstalledApp[]): Set<string> => {
  const next = new Set(blocked);
  apps.forEach(a => next.add(a.packageName));
  return next;
};

/** `blocked` minus every app in `apps`. */
export const deselectAll = (blocked: Iterable<string>, apps: InstalledApp[]): Set<string> => {
  const next = new Set(blocked);
  apps.forEach(a => next.delete(a.packageName));
  return next;
};

/**
 * Block every app in `apps` apart from `exceptions`, which end up unblocked.
 * Packages that aren't in `apps` (e.g. system apps while they are hidden) keep their state.
 */
export const selectAllExcept = (
  blocked: Iterable<string>,
  apps: InstalledApp[],
  exceptions: Set<string>,
): Set<string> => {
  const next = selectAll(blocked, apps);
  exceptions.forEach(pkg => next.delete(pkg));
  return next;
};

/** Copy of `set` with `value` flipped in or out. */
export const toggled = (set: Iterable<string>, value: string): Set<string> => {
  const next = new Set(set);
  if (!next.delete(value)) next.add(value);
  return next;
};
