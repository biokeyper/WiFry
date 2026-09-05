import React, { createContext, useCallback, useContext, useState } from 'react';
import { ThemedAlertModal, AlertConfig } from './ThemedAlert';

// ─── Context ──────────────────────────────────────────────────────────────────

interface AlertContextValue {
  showAlert: (config: Omit<AlertConfig, 'visible'>) => void;
}

const AlertContext = createContext<AlertContextValue>({
  showAlert: () => {},
});

// ─── Hook ─────────────────────────────────────────────────────────────────────

/** Use this instead of local alertConfig state in any screen. */
export const useAlert = () => useContext(AlertContext);

// ─── Provider ─────────────────────────────────────────────────────────────────

/**
 * Wraps the app once. Renders a single shared ThemedAlertModal driven by context,
 * eliminating the duplicated alertConfig state in every screen.
 */
export const AlertProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [config, setConfig] = useState<AlertConfig>({
    visible: false,
    title: '',
    message: '',
  });

  const showAlert = useCallback((cfg: Omit<AlertConfig, 'visible'>) => {
    setConfig({ ...cfg, visible: true });
  }, []);

  const handleClose = useCallback(() => {
    setConfig(prev => ({ ...prev, visible: false }));
  }, []);

  return (
    <AlertContext.Provider value={{ showAlert }}>
      {children}
      <ThemedAlertModal config={config} onClose={handleClose} />
    </AlertContext.Provider>
  );
};
