import React, { useState, useEffect, useCallback } from 'react';
import {
  View,
  Text,
  StyleSheet,
  FlatList,
  KeyboardAvoidingView,
  TouchableOpacity,
  Switch,
  TextInput,
  Modal,
  ActivityIndicator,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { AppStore, FocusProfile } from '../store/appStore';
import { WiFryBridge, InstalledApp } from '../native/WiFryBridge';
import { Colors, Typography, Spacing, Radius } from '../styles/theme';
import { useAlert } from '../components/AlertProvider';
import { AppPickerToolbar } from '../components/AppPickerToolbar';
import { useAppPicker } from '../components/useAppPicker';
import { deselectAll, selectAll, toggled } from '../utils/appSelection';

const DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];

const formatTime = (h: number, m: number) =>
  `${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}`;

/** Generate unique profile ID using timestamp + random string */
const makeId = (): string => {
  return Date.now().toString(36) + Math.random().toString(36).substring(2, 9);
};

/** Persist profiles to AppStore and sync schedules natively */
const persistProfiles = (profiles: FocusProfile[]) => {
  AppStore.setFocusProfiles(profiles);
  WiFryBridge.syncFocusProfiles(profiles).catch(() => {});
};

export const FocusProfilesScreen: React.FC = () => {
  const insets = useSafeAreaInsets();
  const { showAlert } = useAlert();
  const [profiles, setProfiles] = useState<FocusProfile[]>(() => AppStore.getFocusProfiles());
  const [editingProfile, setEditingProfile] = useState<FocusProfile | null>(null);
  const [showModal, setShowModal] = useState(false);

  const saveProfile = (profile: FocusProfile) => {
    setProfiles(prev => {
      const idx = prev.findIndex(p => p.id === profile.id);
      const next = idx >= 0
        ? prev.map(p => (p.id === profile.id ? profile : p))
        : [...prev, profile];
      persistProfiles(next);
      return next;
    });
    setShowModal(false);
    setEditingProfile(null);
  };

  const deleteProfile = useCallback((id: string) => {
    showAlert({
      title: 'Delete Profile',
      message: 'Are you sure you want to delete this focus profile?',
      icon: '🗑️',
      confirmText: 'Delete',
      cancelText: 'Cancel',
      onConfirm: () => {
        setProfiles(prev => {
          const next = prev.filter(p => p.id !== id);
          persistProfiles(next);
          if (next.length === 0) WiFryBridge.cancelFocusProfiles().catch(() => {});
          return next;
        });
      },
    });
  }, [showAlert]);

  const toggleProfileEnabled = (id: string, enabled: boolean) => {
    setProfiles(prev => {
      const next = prev.map(p => (p.id === id ? { ...p, enabled } : p));
      persistProfiles(next);
      return next;
    });
  };

  const openNew = () => {
    setEditingProfile({
      id: makeId(),
      name: '',
      blockedPackages: [],
      startHour: 9,
      startMinute: 0,
      endHour: 17,
      endMinute: 0,
      activeDays: [1, 2, 3, 4, 5], // Mon–Fri
      enabled: true,
    });
    setShowModal(true);
  };

  const renderProfile = useCallback(({ item: profile }: { item: FocusProfile }) => (
    <View style={[styles.profileCard, !profile.enabled && styles.profileCardDisabled]}>
      <View style={styles.profileHeader}>
        <View style={styles.flex}>
          <Text style={styles.profileName}>{profile.name || 'Unnamed Profile'}</Text>
          <Text style={styles.profileTime}>
            {formatTime(profile.startHour, profile.startMinute)} – {formatTime(profile.endHour, profile.endMinute)}
          </Text>
          <Text style={styles.profileDays}>
            {profile.activeDays.map(d => DAYS[d]).join(' · ')}
          </Text>
        </View>
        <Switch
          value={profile.enabled}
          onValueChange={v => toggleProfileEnabled(profile.id, v)}
          trackColor={{ false: Colors.border, true: Colors.primaryDark }}
          thumbColor={profile.enabled ? Colors.primary : Colors.textMuted}
          accessibilityLabel={`Enable ${profile.name || 'profile'}`}
        />
      </View>

      <View style={styles.profileMeta}>
        <View style={styles.metaBadge}>
          <Text style={styles.metaBadgeText}>
            🔒 {profile.blockedPackages.length} app{profile.blockedPackages.length !== 1 ? 's' : ''} specified
          </Text>
        </View>
      </View>

      <View style={styles.profileActions}>
        <TouchableOpacity
          style={styles.actionEdit}
          onPress={() => { setEditingProfile(profile); setShowModal(true); }}
          activeOpacity={0.7}
          accessibilityRole="button"
          accessibilityLabel={`Edit ${profile.name || 'profile'}`}
        >
          <Text style={styles.actionEditText}>Edit</Text>
        </TouchableOpacity>
        <TouchableOpacity
          style={styles.actionDelete}
          onPress={() => deleteProfile(profile.id)}
          activeOpacity={0.7}
          accessibilityRole="button"
          accessibilityLabel={`Delete ${profile.name || 'profile'}`}
        >
          <Text style={styles.actionDeleteText}>Delete</Text>
        </TouchableOpacity>
      </View>
    </View>
  ), [deleteProfile]);

  return (
    <View style={[styles.root, { paddingTop: Math.max(insets.top + 8, 44) }]}>
      <View style={styles.titleRow}>
        <Text style={styles.pageTitle}>Focus Profiles</Text>
        <TouchableOpacity
          style={styles.addBtn}
          onPress={openNew}
          activeOpacity={0.8}
          accessibilityRole="button"
          accessibilityLabel="Create new focus profile"
        >
          <Text style={styles.addBtnText}>+ New</Text>
        </TouchableOpacity>
      </View>

      <Text style={styles.pageDesc}>
        Automatically isolate distracting apps during scheduled time windows.
      </Text>

      <FlatList
        data={profiles}
        renderItem={renderProfile}
        keyExtractor={item => item.id}
        showsVerticalScrollIndicator={false}
        initialNumToRender={10}
        ListEmptyComponent={
          <View style={styles.emptyState}>
            <Text style={styles.emptyIcon}>🎯</Text>
            <Text style={styles.emptyTitle}>No Focus Profiles</Text>
            <Text style={styles.emptyDesc}>
              Create a profile to automatically block apps during your work hours.
            </Text>
            <TouchableOpacity
              style={styles.emptyBtn}
              onPress={openNew}
              activeOpacity={0.8}
              accessibilityRole="button"
            >
              <Text style={styles.emptyBtnText}>Create First Profile</Text>
            </TouchableOpacity>
          </View>
        }
        contentContainerStyle={styles.listContent}
      />

      {/* ── Edit Modal ── */}
      {editingProfile && (
        <ProfileEditModal
          profile={editingProfile}
          visible={showModal}
          onSave={saveProfile}
          onCancel={() => { setShowModal(false); setEditingProfile(null); }}
        />
      )}
    </View>
  );
};

// ─── Profile Edit Modal ─────────────────────────────────────────────────────

interface ModalProps {
  profile: FocusProfile;
  visible: boolean;
  onSave: (p: FocusProfile) => void;
  onCancel: () => void;
}

const ProfileEditModal: React.FC<ModalProps> = ({ profile, visible, onSave, onCancel }) => {
  const insets = useSafeAreaInsets();
  const { showAlert } = useAlert();
  const [draft, setDraft] = useState<FocusProfile>({ ...profile });
  const [installedApps, setInstalledApps] = useState<InstalledApp[]>([]);
  const [loadingApps, setLoadingApps] = useState(true);
  // Back presses inside a Modal arrive through onRequestClose, not BackHandler.
  const picker = useAppPicker(installedApps, false);

  useEffect(() => {
    let isMounted = true;
    WiFryBridge.getInstalledApps(false)
      .then(apps => {
        if (isMounted) {
          apps.sort((a, b) => a.appName.localeCompare(b.appName));
          setInstalledApps(apps);
        }
      })
      .catch(() => {})
      .finally(() => {
        if (isMounted) setLoadingApps(false);
      });
    return () => { isMounted = false; };
  }, []);

  const toggleDay = (day: number) => {
    setDraft(prev => ({
      ...prev,
      activeDays: prev.activeDays.includes(day)
        ? prev.activeDays.filter(d => d !== day)
        : [...prev.activeDays, day].sort(),
    }));
  };

  const setBlocked = (update: (blocked: string[]) => Set<string>) =>
    setDraft(prev => ({ ...prev, blockedPackages: Array.from(update(prev.blockedPackages)) }));

  const toggleAppInProfile = useCallback((pkgName: string) => {
    setDraft(prev => ({
      ...prev,
      blockedPackages: Array.from(toggled(prev.blockedPackages, pkgName)),
    }));
  }, []);

  const applyExcept = () => {
    setBlocked(picker.previewExcept);
    picker.close();
  };

  const handleSave = () => {
    if (!draft.name.trim()) {
      showAlert({
        title: 'Name Required',
        message: 'Please give this focus profile a name.',
        icon: '⚠️',
        confirmText: 'OK',
      });
      return;
    }
    onSave(draft);
  };

  const { exceptions, toggleException } = picker;
  const renderApp = useCallback(({ item: app }: { item: InstalledApp }) => {
    const selected = exceptions
      ? !exceptions.has(app.packageName)
      : draft.blockedPackages.includes(app.packageName);
    const onToggle = () =>
      (exceptions ? toggleException : toggleAppInProfile)(app.packageName);
    return (
      <TouchableOpacity
        style={[modalStyles.appItemRow, selected && modalStyles.appItemRowSelected]}
        onPress={onToggle}
        activeOpacity={0.75}
        accessibilityRole="checkbox"
        accessibilityState={{ checked: selected }}
        accessibilityLabel={app.appName}
      >
        <View style={modalStyles.flex}>
          <Text style={modalStyles.appNameText}>{app.appName}</Text>
          <Text style={modalStyles.appPkgText}>{app.packageName}</Text>
        </View>
        <Switch
          value={selected}
          onValueChange={onToggle}
          trackColor={{ false: Colors.border, true: Colors.dangerDark }}
          thumbColor={selected ? Colors.danger : Colors.textMuted}
          accessibilityLabel={`Block ${app.appName}`}
        />
      </TouchableOpacity>
    );
  }, [draft.blockedPackages, toggleAppInProfile, exceptions, toggleException]);

  const toolbar = (
    <AppPickerToolbar
      picker={picker}
      totalCount={installedApps.length}
      visibleBlockedCount={
        picker.visibleApps.filter(a => draft.blockedPackages.includes(a.packageName)).length
      }
      onSelectAll={() => setBlocked(blocked => selectAll(blocked, picker.visibleApps))}
      onClear={() => setBlocked(blocked => deselectAll(blocked, picker.visibleApps))}
      onApplyExcept={applyExcept}
    />
  );

  return (
    <Modal
      visible={visible}
      animationType="slide"
      presentationStyle="fullScreen"
      onRequestClose={() => {
        if (picker.isOpen) picker.close();
      }}
    >
      <KeyboardAvoidingView behavior="padding" style={modalStyles.root}>
        {/* Top Header bar with safe area inset */}
        <View style={[modalStyles.header, { paddingTop: Math.max(insets.top + 8, 24) }]}>
          <Text style={modalStyles.title}>Configure Focus Profile</Text>
          <Text style={modalStyles.subtitle}>Set quiet hours &amp; app blocklists</Text>
        </View>

        {picker.isOpen && <View style={modalStyles.pinnedToolbar}>{toolbar}</View>}

        <FlatList
          {...picker.listProps}
          renderItem={renderApp}
          keyExtractor={item => item.packageName}
          initialNumToRender={15}
          maxToRenderPerBatch={10}
          windowSize={5}
          showsVerticalScrollIndicator={false}
          ListHeaderComponent={picker.isOpen ? undefined : (
            <>
              {/* PROFILE NAME */}
              <Text style={modalStyles.label}>PROFILE NAME</Text>
              <TextInput
                style={modalStyles.input}
                value={draft.name}
                onChangeText={name => setDraft(p => ({ ...p, name }))}
                placeholder="e.g. Deep Work Block"
                placeholderTextColor={Colors.textMuted}
                accessibilityLabel="Profile name"
              />

              {/* ACTIVE DAYS */}
              <Text style={modalStyles.label}>ACTIVE DAYS</Text>
              <View style={modalStyles.dayRow}>
                {DAYS.map((d, i) => (
                  <TouchableOpacity
                    key={d}
                    style={[modalStyles.dayChip, draft.activeDays.includes(i) && modalStyles.dayChipActive]}
                    onPress={() => toggleDay(i)}
                    activeOpacity={0.7}
                    accessibilityRole="checkbox"
                    accessibilityState={{ checked: draft.activeDays.includes(i) }}
                    accessibilityLabel={d}
                  >
                    <Text style={[modalStyles.dayText, draft.activeDays.includes(i) && modalStyles.dayTextActive]}>
                      {d}
                    </Text>
                  </TouchableOpacity>
                ))}
              </View>

              {/* TIME WINDOW */}
              <Text style={modalStyles.label}>TIME WINDOW (24-HOUR SELECTOR)</Text>
              <View style={modalStyles.timeRow}>
                <View style={modalStyles.timePicker}>
                  <Text style={modalStyles.timeLabel}>Start Hour ({draft.startHour.toString().padStart(2, '0')}:00)</Text>
                  <View style={modalStyles.hourRow}>
                    {Array.from({ length: 24 }, (_, i) => i).map(h => (
                      <TouchableOpacity
                        key={h}
                        style={[modalStyles.hourChip, draft.startHour === h && modalStyles.hourChipActive]}
                        onPress={() => setDraft(p => ({ ...p, startHour: h }))}
                        activeOpacity={0.7}
                        accessibilityRole="radio"
                        accessibilityState={{ selected: draft.startHour === h }}
                        accessibilityLabel={`${h}:00`}
                      >
                        <Text style={[modalStyles.hourText, draft.startHour === h && modalStyles.hourTextActive]}>
                          {h.toString().padStart(2, '0')}:00
                        </Text>
                      </TouchableOpacity>
                    ))}
                  </View>
                </View>
                <View style={modalStyles.timePicker}>
                  <Text style={modalStyles.timeLabel}>End Hour ({draft.endHour.toString().padStart(2, '0')}:00)</Text>
                  <View style={modalStyles.hourRow}>
                    {Array.from({ length: 24 }, (_, i) => i).map(h => (
                      <TouchableOpacity
                        key={h}
                        style={[modalStyles.hourChip, draft.endHour === h && modalStyles.hourChipActive]}
                        onPress={() => setDraft(p => ({ ...p, endHour: h }))}
                        activeOpacity={0.7}
                        accessibilityRole="radio"
                        accessibilityState={{ selected: draft.endHour === h }}
                        accessibilityLabel={`${h}:00`}
                      >
                        <Text style={[modalStyles.hourText, draft.endHour === h && modalStyles.hourTextActive]}>
                          {h.toString().padStart(2, '0')}:00
                        </Text>
                      </TouchableOpacity>
                    ))}
                  </View>
                </View>
              </View>

              {/* APPS TO ISOLATE */}
              <View style={modalStyles.sectionHeaderRow}>
                <Text style={modalStyles.labelInline}>APPS TO ISOLATE FOR THIS PROFILE</Text>
                <View style={modalStyles.selectedBadge}>
                  <Text style={modalStyles.selectedBadgeText}>{draft.blockedPackages.length} selected</Text>
                </View>
              </View>

              {toolbar}

              {loadingApps && (
                <ActivityIndicator size="small" color={Colors.primary} style={modalStyles.loader} />
              )}
            </>
          )}
          ListEmptyComponent={loadingApps ? undefined : <Text style={modalStyles.emptyText}>No apps found</Text>}
          contentContainerStyle={modalStyles.listContent}
        />

        {/* Sticky Action Footer — hidden while picking apps to leave room for the results */}
        {!picker.isOpen && (
        <View style={[modalStyles.footer, { paddingBottom: Math.max(insets.bottom + 12, 16) }]}>
          <TouchableOpacity
            style={modalStyles.footerBtnCancel}
            onPress={onCancel}
            activeOpacity={0.8}
            accessibilityRole="button"
            accessibilityLabel="Cancel"
          >
            <Text style={modalStyles.footerBtnCancelText}>Cancel</Text>
          </TouchableOpacity>

          <TouchableOpacity
            style={modalStyles.footerBtnSave}
            onPress={handleSave}
            activeOpacity={0.85}
            accessibilityRole="button"
            accessibilityLabel="Save profile"
          >
            <Text style={modalStyles.footerBtnSaveText}>Save Profile</Text>
          </TouchableOpacity>
        </View>
        )}
      </KeyboardAvoidingView>
    </Modal>
  );
};

const styles = StyleSheet.create({
  flex: { flex: 1 },
  listContent: { paddingBottom: 100 },
  root: { flex: 1, backgroundColor: Colors.bg, paddingHorizontal: Spacing.lg },
  titleRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 },
  pageTitle: { color: Colors.textPrimary, fontSize: Typography.fontSizes['2xl'], fontWeight: Typography.fontWeights.extrabold },
  pageDesc: { color: Colors.textSecondary, fontSize: Typography.fontSizes.sm, marginBottom: Spacing.xl, lineHeight: 18 },
  addBtn: { backgroundColor: Colors.primaryGlow, borderRadius: Radius.md, paddingHorizontal: 16, paddingVertical: 8, borderWidth: 1, borderColor: Colors.primary },
  addBtnText: { color: Colors.primary, fontWeight: Typography.fontWeights.bold, fontSize: Typography.fontSizes.sm },
  emptyState: { alignItems: 'center', paddingTop: 60 },
  emptyIcon: { fontSize: 52, marginBottom: 16 },
  emptyTitle: { color: Colors.textPrimary, fontSize: Typography.fontSizes.xl, fontWeight: Typography.fontWeights.bold, marginBottom: 8 },
  emptyDesc: { color: Colors.textSecondary, fontSize: Typography.fontSizes.sm, textAlign: 'center', lineHeight: 20, paddingHorizontal: 24, marginBottom: 24 },
  emptyBtn: { backgroundColor: Colors.primary, borderRadius: Radius.md, paddingHorizontal: 24, paddingVertical: 12 },
  emptyBtnText: { color: '#000', fontWeight: Typography.fontWeights.bold, fontSize: Typography.fontSizes.base },
  profileCard: { backgroundColor: Colors.bgCard, borderRadius: Radius.lg, padding: Spacing.lg, marginBottom: Spacing.md, borderWidth: 1, borderColor: Colors.border },
  profileCardDisabled: { opacity: 0.5 },
  profileHeader: { flexDirection: 'row', alignItems: 'flex-start', marginBottom: 10 },
  profileName: { color: Colors.textPrimary, fontSize: Typography.fontSizes.lg, fontWeight: Typography.fontWeights.bold },
  profileTime: { color: Colors.primary, fontSize: Typography.fontSizes.base, marginTop: 2 },
  profileDays: { color: Colors.textSecondary, fontSize: Typography.fontSizes.sm, marginTop: 2 },
  profileMeta: { flexDirection: 'row', marginBottom: 12 },
  metaBadge: { backgroundColor: Colors.dangerBg, borderRadius: Radius.full, paddingHorizontal: 10, paddingVertical: 3, borderWidth: 1, borderColor: Colors.danger },
  metaBadgeText: { color: Colors.danger, fontSize: Typography.fontSizes.xs, fontWeight: Typography.fontWeights.bold },
  profileActions: { flexDirection: 'row', gap: 10 },
  actionEdit: { flex: 1, backgroundColor: Colors.bgInput, borderRadius: Radius.sm, paddingVertical: 8, alignItems: 'center', borderWidth: 1, borderColor: Colors.border },
  actionEditText: { color: Colors.primary, fontWeight: Typography.fontWeights.semibold, fontSize: Typography.fontSizes.sm },
  actionDelete: { flex: 1, backgroundColor: Colors.dangerBg, borderRadius: Radius.sm, paddingVertical: 8, alignItems: 'center', borderWidth: 1, borderColor: Colors.danger },
  actionDeleteText: { color: Colors.danger, fontWeight: Typography.fontWeights.semibold, fontSize: Typography.fontSizes.sm },
});

const modalStyles = StyleSheet.create({
  flex: { flex: 1 },
  loader: { marginVertical: 20 },
  listContent: { paddingHorizontal: Spacing.lg, paddingBottom: 120 },
  root: { flex: 1, backgroundColor: Colors.bg },
  header: {
    paddingHorizontal: Spacing.lg,
    paddingBottom: Spacing.md,
    borderBottomWidth: 1,
    borderBottomColor: Colors.border,
    backgroundColor: Colors.bgCard,
  },
  title: { color: Colors.textPrimary, fontSize: Typography.fontSizes.xl, fontWeight: Typography.fontWeights.extrabold },
  subtitle: { color: Colors.textSecondary, fontSize: Typography.fontSizes.xs, marginTop: 2 },
  label: { color: Colors.textMuted, fontSize: Typography.fontSizes.xs, fontWeight: Typography.fontWeights.bold, letterSpacing: 1.2, marginBottom: 8, marginTop: Spacing.lg },
  sectionHeaderRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginTop: Spacing.lg, marginBottom: 8 },
  labelInline: { color: Colors.textMuted, fontSize: Typography.fontSizes.xs, fontWeight: Typography.fontWeights.bold, letterSpacing: 1.2 },
  selectedBadge: { backgroundColor: Colors.dangerBg, borderRadius: Radius.full, paddingHorizontal: 8, paddingVertical: 2, borderWidth: 1, borderColor: Colors.danger },
  selectedBadgeText: { color: Colors.danger, fontSize: 10, fontWeight: Typography.fontWeights.bold },
  input: { backgroundColor: Colors.bgInput, color: Colors.textPrimary, borderRadius: Radius.md, paddingHorizontal: 16, paddingVertical: 12, fontSize: Typography.fontSizes.base, borderWidth: 1, borderColor: Colors.border },
  pinnedToolbar: { paddingHorizontal: Spacing.lg, paddingTop: Spacing.md },
  emptyText: { color: Colors.textMuted, textAlign: 'center', marginTop: 40, fontSize: Typography.fontSizes.base },
  dayRow: { flexDirection: 'row', gap: 6 },
  dayChip: { flex: 1, alignItems: 'center', paddingVertical: 8, borderRadius: Radius.sm, borderWidth: 1, borderColor: Colors.border, backgroundColor: Colors.bgInput },
  dayChipActive: { borderColor: Colors.primary, backgroundColor: Colors.primaryGlow },
  dayText: { color: Colors.textMuted, fontSize: Typography.fontSizes.xs, fontWeight: Typography.fontWeights.medium },
  dayTextActive: { color: Colors.primary, fontWeight: Typography.fontWeights.bold },
  timeRow: { gap: 12 },
  timePicker: {},
  timeLabel: { color: Colors.textSecondary, fontSize: Typography.fontSizes.sm, marginBottom: 6 },
  hourRow: { flexDirection: 'row', flexWrap: 'wrap', gap: 6 },
  hourChip: { paddingHorizontal: 12, paddingVertical: 7, borderRadius: Radius.sm, borderWidth: 1, borderColor: Colors.border, backgroundColor: Colors.bgInput },
  hourChipActive: { borderColor: Colors.primary, backgroundColor: Colors.primaryGlow },
  hourText: { color: Colors.textMuted, fontSize: Typography.fontSizes.xs },
  hourTextActive: { color: Colors.primary, fontWeight: Typography.fontWeights.bold },
  appItemRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', backgroundColor: Colors.bgCard, padding: 12, borderRadius: Radius.md, borderWidth: 1, borderColor: Colors.border, marginBottom: 6 },
  appItemRowSelected: { borderColor: Colors.danger, backgroundColor: Colors.dangerBg },
  appNameText: { color: Colors.textPrimary, fontSize: Typography.fontSizes.sm, fontWeight: Typography.fontWeights.semibold },
  appPkgText: { color: Colors.textMuted, fontSize: 10, marginTop: 1 },
  footer: {
    flexDirection: 'row',
    gap: 12,
    paddingHorizontal: Spacing.lg,
    paddingTop: 12,
    backgroundColor: Colors.bgCard,
    borderTopWidth: 1,
    borderTopColor: Colors.border,
  },
  footerBtnCancel: {
    flex: 1,
    backgroundColor: Colors.bgInput,
    borderRadius: Radius.md,
    paddingVertical: 14,
    alignItems: 'center',
    borderWidth: 1,
    borderColor: Colors.border,
  },
  footerBtnCancelText: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.base,
    fontWeight: Typography.fontWeights.bold,
  },
  footerBtnSave: {
    flex: 2,
    backgroundColor: Colors.primary,
    borderRadius: Radius.md,
    paddingVertical: 14,
    alignItems: 'center',
    shadowColor: Colors.primary,
    shadowOffset: { width: 0, height: 4 },
    shadowOpacity: 0.3,
    shadowRadius: 8,
    elevation: 4,
  },
  footerBtnSaveText: {
    color: Colors.bg,
    fontSize: Typography.fontSizes.base,
    fontWeight: Typography.fontWeights.extrabold,
  },
});
