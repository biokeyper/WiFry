/**
 * WiFry Design System — Dark Mode
 * Brand: Deep Space Navy + Electric Cyan + Amber Alerts
 */
export const Colors = {
  // Backgrounds
  bg: '#080d18',
  bgCard: '#0f1829',
  bgCardHover: '#162035',
  bgInput: '#111c30',

  // Primary brand
  primary: '#38bdf8',       // electric cyan
  primaryDark: '#0ea5e9',
  primaryGlow: 'rgba(56,189,248,0.15)',

  // Alert states
  danger: '#ef4444',
  dangerDark: '#dc2626',
  dangerBg: 'rgba(239,68,68,0.12)',
  success: '#22c55e',
  successDark: '#16a34a',
  successBg: 'rgba(34,197,94,0.12)',
  warning: '#f59e0b',
  warningBg: 'rgba(245,158,11,0.12)',

  // Text
  textPrimary: '#f1f5f9',
  textSecondary: '#94a3b8',
  textMuted: '#475569',
  textDisabled: '#334155',

  // Borders
  border: '#1e2d47',
  borderLight: '#253652',

  // Firewall states
  blocked: '#ef4444',
  allowed: '#1e3a5f',
  game: '#a78bfa',       // purple for game badge
  gameBg: 'rgba(167,139,250,0.12)',
};

export const Typography = {
  fontSizes: {
    xs: 11,
    sm: 13,
    base: 15,
    lg: 17,
    xl: 20,
    '2xl': 24,
    '3xl': 30,
  },
  fontWeights: {
    regular: '400' as const,
    medium: '500' as const,
    semibold: '600' as const,
    bold: '700' as const,
    extrabold: '800' as const,
  },
};

export const Spacing = {
  xs: 4,
  sm: 8,
  md: 12,
  lg: 16,
  xl: 24,
  '2xl': 32,
  '3xl': 48,
};

export const Radius = {
  sm: 6,
  md: 10,
  lg: 14,
  xl: 20,
  full: 9999,
};

export const Shadows = {
  card: {
    shadowColor: '#38bdf8',
    shadowOffset: { width: 0, height: 2 },
    shadowOpacity: 0.08,
    shadowRadius: 8,
    elevation: 4,
  },
};
