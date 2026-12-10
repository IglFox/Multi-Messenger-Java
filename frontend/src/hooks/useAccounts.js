import { useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api.js';

export function useAccounts({ sessionEpochRef, onUnauthorized, activeAccountId = null }) {
  const [accounts, setAccounts] = useState([]);
  const [selectedAccountId, setSelectedAccountId] = useState(null);
  const [rateLimitTick, setRateLimitTick] = useState(0);

  const onUnauthorizedRef = useRef(onUnauthorized);
  onUnauthorizedRef.current = onUnauthorized;

  const activeAccount = activeAccountId
    ? accounts.find((a) => a.id === activeAccountId) || null
    : null;
  const rawRateLimitUntil = activeAccount?.rateLimitUntil || null;
  const activeRateLimitUntil =
    rawRateLimitUntil && new Date(rawRateLimitUntil).getTime() > Date.now()
      ? rawRateLimitUntil
      : null;

  useEffect(() => {
    if (!activeRateLimitUntil) return;
    const ms = new Date(activeRateLimitUntil).getTime() - Date.now() + 250;
    if (ms <= 0) return;
    const id = setTimeout(() => setRateLimitTick((t) => t + 1), ms);
    return () => clearTimeout(id);
  }, [activeRateLimitUntil, rateLimitTick]);

  const resetAccountsState = useCallback(() => {
    setAccounts([]);
    setSelectedAccountId(null);
  }, []);

  const setAccountRateLimit = useCallback((accountId, rateLimitUntil) => {
    setAccounts((prev) =>
      prev.map((a) => (a.id === accountId ? { ...a, rateLimitUntil } : a))
    );
  }, []);

  const handleStompAccountStatus = useCallback((evt) => {
    const epoch = sessionEpochRef.current;
    if (evt?.accountId) {
      setAccounts((prev) =>
        prev.map((acc) =>
          acc.id === evt.accountId
            ? {
                ...acc,
                status: evt.status ?? acc.status,
                presenceMode: evt.presenceMode ?? acc.presenceMode,
                selfPresence: evt.selfPresence ?? acc.selfPresence,
                rateLimitUntil:
                  evt.rateLimitUntil !== undefined ? evt.rateLimitUntil : acc.rateLimitUntil,
                rateLimitReason:
                  evt.rateLimitReason !== undefined ? evt.rateLimitReason : acc.rateLimitReason,
              }
            : acc
        )
      );
      return;
    }
    api
      .listAccounts()
      .then((list) => {
        if (epoch === sessionEpochRef.current) setAccounts(list);
      })
      .catch(() => {});
  }, [sessionEpochRef]);

  const handleChangeAccountPresence = useCallback(async (accountId, presenceMode, status = null) => {
    try {
      const updated = await api.updateAccountPresence(accountId, presenceMode, status);
      if (updated) {
        setAccounts((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
      }
    } catch (err) {
      if (err?.status === 401) {
        onUnauthorizedRef.current?.();
      }
    }
  }, []);

  return {
    accounts,
    setAccounts,
    selectedAccountId,
    setSelectedAccountId,
    activeAccount,
    activeRateLimitUntil,
    resetAccountsState,
    setAccountRateLimit,
    handleStompAccountStatus,
    handleChangeAccountPresence,
  };
}
