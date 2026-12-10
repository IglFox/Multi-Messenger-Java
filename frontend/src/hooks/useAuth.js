import { useCallback, useEffect, useRef, useState } from 'react';
import { api, clearAuth, getSavedAuth } from '../api.js';
import { clearMediaCache } from '../lib/mediaCache.js';

export function useAuth(onLogoutReset) {
  const [auth, setAuth] = useState(() => getSavedAuth());
  const sessionEpochRef = useRef(0);
  const syncedTokenRef = useRef(null);
  const onLogoutResetRef = useRef(onLogoutReset);
  useEffect(() => {
    onLogoutResetRef.current = onLogoutReset;
  }, [onLogoutReset]);

  const logout = useCallback(() => {
    sessionEpochRef.current += 1;
    syncedTokenRef.current = null;
    clearMediaCache();
    clearAuth();
    setAuth(null);
    onLogoutResetRef.current?.();
  }, []);

  useEffect(() => {
    if (!auth) return;
    let idleTimer = null;
    let lastSent = null;

    const sendState = (state, keepalive = false) => {
      if (lastSent === state && state !== 'ACTIVE') return;
      lastSent = state;
      api.reportActivity(state, keepalive).catch(() => {});
    };

    const scheduleIdle = () => {
      if (idleTimer) clearTimeout(idleTimer);
      idleTimer = setTimeout(() => {
        idleTimer = null;
        sendState('IDLE');
      }, 12000);
    };

    const handleVisible = () => {
      if (idleTimer) {
        clearTimeout(idleTimer);
        idleTimer = null;
      }
      if (document.visibilityState === 'visible') {
        sendState('ACTIVE');
      } else {
        scheduleIdle();
      }
    };

    const handleBlur = () => scheduleIdle();
    const handleFocus = () => {
      if (document.visibilityState === 'visible') {
        handleVisible();
      }
    };
    const handlePageHide = () => {
      if (idleTimer) clearTimeout(idleTimer);
      sendState('OFFLINE', true);
    };

    handleVisible();
    document.addEventListener('visibilitychange', handleVisible);
    window.addEventListener('focus', handleFocus);
    window.addEventListener('blur', handleBlur);
    window.addEventListener('pagehide', handlePageHide);

    return () => {
      if (idleTimer) clearTimeout(idleTimer);
      document.removeEventListener('visibilitychange', handleVisible);
      window.removeEventListener('focus', handleFocus);
      window.removeEventListener('blur', handleBlur);
      window.removeEventListener('pagehide', handlePageHide);
    };
  }, [auth]);

  return {
    auth,
    setAuth,
    logout,
    sessionEpochRef,
    syncedTokenRef,
  };
}
