import React from 'react';
import { View, Text, TextInput, TouchableOpacity, StyleSheet } from 'react-native';
import { Colors, Typography, Spacing, Radius } from '../styles/theme';
import { AppPicker } from './useAppPicker';

interface Props {
  picker: AppPicker;
  totalCount: number;
  /** How many of the currently listed apps are already blocked. */
  visibleBlockedCount: number;
  /** Both act on the currently listed apps, i.e. on the search results while searching. */
  onSelectAll: () => void;
  onClear: () => void;
  onApplyExcept: () => void;
}

interface ActionProps {
  label: string;
  onPress: () => void;
  disabled?: boolean;
  primary?: boolean;
}

const Action: React.FC<ActionProps> = ({ label, onPress, disabled, primary }) => (
  <TouchableOpacity
    style={[styles.action, primary && styles.actionPrimary, disabled && styles.actionDisabled]}
    onPress={onPress}
    disabled={disabled}
    activeOpacity={0.7}
    accessibilityRole="button"
    accessibilityState={{ disabled: !!disabled }}
  >
    <Text style={[styles.actionText, primary && styles.actionTextPrimary]} numberOfLines={1}>
      {label}
    </Text>
  </TouchableOpacity>
);

/** Search box + bulk selection actions for a list of apps. */
export const AppPickerToolbar: React.FC<Props> = ({
  picker,
  totalCount,
  visibleBlockedCount,
  onSelectAll,
  onClear,
  onApplyExcept,
}) => {
  const { isOpen, search, exceptions, visibleApps } = picker;
  const listed = visibleApps.length;
  const searching = search.trim() !== '';
  const keepCount = exceptions?.size ?? 0;

  return (
    <View>
      {isOpen ? (
        <View style={styles.searchRow}>
          <TextInput
            style={[styles.searchBar, styles.searchInput]}
            placeholder="Search apps…"
            placeholderTextColor={Colors.textMuted}
            value={search}
            onChangeText={picker.setSearch}
            autoFocus={picker.searchOpen}
            autoCorrect={false}
            autoCapitalize="none"
            returnKeyType="search"
            clearButtonMode="while-editing"
            accessibilityLabel="Search apps"
            accessibilityHint="Filter the app list below"
          />
          <TouchableOpacity
            style={styles.closeBtn}
            onPress={picker.close}
            activeOpacity={0.7}
            accessibilityRole="button"
          >
            <Text style={styles.closeText}>{exceptions ? 'Cancel' : 'Done'}</Text>
          </TouchableOpacity>
        </View>
      ) : (
        <TouchableOpacity
          style={styles.searchBar}
          onPress={picker.openSearch}
          activeOpacity={0.7}
          accessibilityRole="search"
          accessibilityLabel="Search apps"
        >
          <Text style={styles.searchPlaceholder}>Search apps…</Text>
        </TouchableOpacity>
      )}

      {exceptions ? (
        <>
          <Text style={styles.hint}>Tap the apps to keep online. All the others get isolated.</Text>
          <View style={styles.actions}>
            <Action
              primary
              label={`Isolate ${totalCount - keepCount}, keep ${keepCount} online`}
              onPress={onApplyExcept}
              disabled={keepCount === 0}
            />
          </View>
        </>
      ) : (
        <View style={styles.actions}>
          <Action
            label={searching ? `Select ${listed} found` : 'Select all'}
            onPress={onSelectAll}
            disabled={visibleBlockedCount === listed}
          />
          <Action label="All except…" onPress={picker.startExcept} disabled={totalCount === 0} />
          <Action
            label={searching ? 'Clear found' : 'Clear all'}
            onPress={onClear}
            disabled={visibleBlockedCount === 0}
          />
        </View>
      )}
    </View>
  );
};

const styles = StyleSheet.create({
  searchRow: { flexDirection: 'row', alignItems: 'flex-start' },
  searchBar: {
    backgroundColor: Colors.bgInput,
    borderRadius: Radius.md,
    paddingHorizontal: Spacing.lg,
    paddingVertical: 12,
    borderWidth: 1,
    borderColor: Colors.border,
    marginBottom: Spacing.sm,
  },
  searchInput: {
    flex: 1,
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes.base,
    borderColor: Colors.primary,
  },
  searchPlaceholder: { color: Colors.textMuted, fontSize: Typography.fontSizes.base },
  closeBtn: { paddingLeft: Spacing.md, paddingVertical: 13 },
  closeText: {
    color: Colors.primary,
    fontSize: Typography.fontSizes.base,
    fontWeight: Typography.fontWeights.bold,
  },
  hint: {
    color: Colors.textSecondary,
    fontSize: Typography.fontSizes.sm,
    marginBottom: Spacing.sm,
  },
  actions: { flexDirection: 'row', gap: Spacing.sm, marginBottom: Spacing.md },
  action: {
    flex: 1,
    alignItems: 'center',
    paddingVertical: 10,
    paddingHorizontal: Spacing.xs,
    borderRadius: Radius.md,
    borderWidth: 1,
    borderColor: Colors.borderLight,
    backgroundColor: Colors.bgCard,
  },
  actionPrimary: { backgroundColor: Colors.primary, borderColor: Colors.primary },
  actionDisabled: { opacity: 0.4 },
  actionText: {
    color: Colors.primary,
    fontSize: Typography.fontSizes.sm,
    fontWeight: Typography.fontWeights.semibold,
  },
  actionTextPrimary: { color: Colors.bg, fontWeight: Typography.fontWeights.bold },
});
