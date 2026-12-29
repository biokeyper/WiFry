import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  BackHandler,
  FlatList,
  Keyboard,
  NativeScrollEvent,
  NativeSyntheticEvent,
} from 'react-native';
import { InstalledApp } from '../native/WiFryBridge';
import { filterApps, selectAllExcept, toggled } from '../utils/appSelection';

/**
 * State shared by the app pickers (Dashboard firewall list, Focus profile editor).
 *
 * While `isOpen`, the screen should hide everything but the toolbar and the app list, so
 * the search box and its results stay visible above the keyboard.
 *
 * In "all except" mode (`exceptions !== null`) taps only edit the exceptions; nothing is
 * applied until the user confirms.
 */
export const useAppPicker = (apps: InstalledApp[], handleBack: boolean) => {
  const [searchOpen, setSearchOpen] = useState(false);
  const [search, setSearch] = useState('');
  const [exceptions, setExceptions] = useState<Set<string> | null>(null);

  const isOpen = searchOpen || exceptions !== null;
  const visibleApps = useMemo(() => filterApps(apps, search), [apps, search]);

  const openSearch = useCallback(() => setSearchOpen(true), []);
  const startExcept = useCallback(() => {
    Keyboard.dismiss();
    setSearch('');
    setExceptions(new Set());
  }, []);
  const toggleException = useCallback(
    (pkg: string) => setExceptions(prev => prev && toggled(prev, pkg)),
    [],
  );
  const close = useCallback(() => {
    Keyboard.dismiss();
    setSearchOpen(false);
    setSearch('');
    setExceptions(null);
  }, []);

  /** What the blocklist would become if the "all except" draft were applied now. */
  const previewExcept = (blocked: Iterable<string>): Set<string> =>
    exceptions ? selectAllExcept(blocked, apps, exceptions) : new Set(blocked);

  useEffect(() => {
    if (!isOpen || !handleBack) return;
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      close();
      return true;
    });
    return () => sub.remove();
  }, [isOpen, handleBack, close]);

  // Opening the picker removes the content above the list, so start at the top; closing it
  // puts that content back, so return to where the user was once it has been laid out.
  const listRef = useRef<FlatList<InstalledApp>>(null);
  const isOpenRef = useRef(isOpen);
  const closedOffset = useRef(0);
  const restorePending = useRef(false);

  useEffect(() => {
    if (isOpenRef.current === isOpen) return;
    isOpenRef.current = isOpen;
    restorePending.current = !isOpen;
    if (isOpen) listRef.current?.scrollToOffset({ offset: 0, animated: false });
  }, [isOpen]);

  const onScroll = useCallback((e: NativeSyntheticEvent<NativeScrollEvent>) => {
    if (!isOpenRef.current && !restorePending.current) {
      closedOffset.current = e.nativeEvent.contentOffset.y;
    }
  }, []);
  const onContentSizeChange = useCallback(() => {
    if (!restorePending.current) return;
    restorePending.current = false;
    listRef.current?.scrollToOffset({ offset: closedOffset.current, animated: false });
  }, []);

  return {
    /** Spread onto the FlatList that shows `visibleApps`. */
    listProps: {
      ref: listRef,
      data: visibleApps,
      onScroll,
      onContentSizeChange,
      keyboardShouldPersistTaps: 'handled',
      keyboardDismissMode: 'on-drag',
    } as const,
    isOpen,
    searchOpen,
    search,
    setSearch,
    exceptions,
    visibleApps,
    openSearch,
    startExcept,
    toggleException,
    close,
    previewExcept,
  };
};

export type AppPicker = ReturnType<typeof useAppPicker>;
