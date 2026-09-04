import React, { memo } from 'react';
import {
  View,
  Text,
  Image,
  TouchableOpacity,
  StyleSheet,
  Animated,
} from 'react-native';
import { InstalledApp } from '../native/WiFryBridge';
import { Colors, Typography, Spacing, Radius } from '../styles/theme';

interface Props {
  app: InstalledApp;
  isBlocked: boolean;
  onToggle: (packageName: string) => void;
}

const AppListItem = memo(({ app, isBlocked, onToggle }: Props) => {
  const scaleAnim = React.useRef(new Animated.Value(1)).current;

  const handlePress = () => {
    Animated.sequence([
      Animated.timing(scaleAnim, { toValue: 0.95, duration: 80, useNativeDriver: true }),
      Animated.timing(scaleAnim, { toValue: 1, duration: 80, useNativeDriver: true }),
    ]).start();
    onToggle(app.packageName);
  };

  return (
    <Animated.View style={[styles.container, isBlocked && styles.containerBlocked, { transform: [{ scale: scaleAnim }] }]}>
      <Image source={{ uri: app.iconBase64 }} style={styles.icon} />

      <View style={styles.info}>
        <View style={styles.nameRow}>
          <Text style={styles.appName} numberOfLines={1}>{app.appName}</Text>
          {app.isGame && (
            <View style={styles.gameBadge}>
              <Text style={styles.gameBadgeText}>GAME</Text>
            </View>
          )}
        </View>
        <Text style={styles.packageName} numberOfLines={1}>{app.packageName}</Text>
      </View>

      <TouchableOpacity
        style={[styles.toggleBtn, isBlocked ? styles.btnBlocked : styles.btnAllowed]}
        onPress={handlePress}
        activeOpacity={0.7}
      >
        <Text style={[styles.btnText, isBlocked ? styles.btnTextBlocked : styles.btnTextAllowed]}>
          {isBlocked ? '⛔ OFF' : '✅ ON'}
        </Text>
      </TouchableOpacity>
    </Animated.View>
  );
});

const styles = StyleSheet.create({
  container: {
    flexDirection: 'row',
    alignItems: 'center',
    backgroundColor: Colors.bgCard,
    borderRadius: Radius.md,
    padding: Spacing.md,
    marginBottom: Spacing.sm,
    borderWidth: 1,
    borderColor: Colors.border,
  },
  containerBlocked: {
    borderColor: Colors.danger,
    backgroundColor: Colors.dangerBg,
  },
  icon: {
    width: 46,
    height: 46,
    borderRadius: Radius.sm,
    marginRight: Spacing.md,
    backgroundColor: Colors.bgInput,
  },
  info: {
    flex: 1,
    marginRight: Spacing.sm,
  },
  nameRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    marginBottom: 2,
  },
  appName: {
    color: Colors.textPrimary,
    fontSize: Typography.fontSizes.base,
    fontWeight: Typography.fontWeights.semibold,
    flexShrink: 1,
  },
  gameBadge: {
    backgroundColor: Colors.gameBg,
    borderRadius: Radius.full,
    paddingHorizontal: 6,
    paddingVertical: 1,
    borderWidth: 1,
    borderColor: Colors.game,
  },
  gameBadgeText: {
    color: Colors.game,
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.bold,
  },
  packageName: {
    color: Colors.textMuted,
    fontSize: Typography.fontSizes.xs,
  },
  toggleBtn: {
    paddingVertical: 8,
    paddingHorizontal: 14,
    borderRadius: Radius.sm,
    borderWidth: 1,
    minWidth: 72,
    alignItems: 'center',
  },
  btnAllowed: {
    backgroundColor: Colors.allowed,
    borderColor: Colors.border,
  },
  btnBlocked: {
    backgroundColor: Colors.dangerBg,
    borderColor: Colors.danger,
  },
  btnText: {
    fontSize: Typography.fontSizes.xs,
    fontWeight: Typography.fontWeights.bold,
  },
  btnTextAllowed: {
    color: Colors.primary,
  },
  btnTextBlocked: {
    color: Colors.danger,
  },
});

export default AppListItem;
