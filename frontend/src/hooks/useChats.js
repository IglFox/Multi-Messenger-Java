import { useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api.js';

export function useChats({ auth, sessionEpochRef, syncedTokenRef, onUnauthorized }) {
  const [accounts, setAccounts] = useState([]);
  const [allChats, setAllChats] = useState([]);
  const [selectedAccountId, setSelectedAccountId] = useState(null);
  const [unreadChatIds, setUnreadChatIds] = useState(() => new Set());
  const [selectedChat, setSelectedChat] = useState(null);
  const [messages, setMessages] = useState([]);
  const [hasMoreMessages, setHasMoreMessages] = useState(false);
  const [isLoadingMore, setIsLoadingMore] = useState(false);
  const [autoLoadBlocked, setAutoLoadBlocked] = useState(false);
  const [rateLimitTick, setRateLimitTick] = useState(0);
  const [searchQuery, setSearchQuery] = useState('');
  const [searchResults, setSearchResults] = useState(null);
  const [error, setError] = useState('');

  const selectedChatIdRef = useRef(null);
  selectedChatIdRef.current = selectedChat?.id ?? null;
  const chatRefreshTimerRef = useRef(null);
  const onUnauthorizedRef = useRef(onUnauthorized);
  onUnauthorizedRef.current = onUnauthorized;

  const resetChatsState = useCallback(() => {
    if (chatRefreshTimerRef.current) {
      clearTimeout(chatRefreshTimerRef.current);
      chatRefreshTimerRef.current = null;
    }
    setAccounts([]);
    setAllChats([]);
    setSelectedAccountId(null);
    setUnreadChatIds(new Set());
    setSelectedChat(null);
    setMessages([]);
    setHasMoreMessages(false);
    setIsLoadingMore(false);
    setAutoLoadBlocked(false);
    setSearchQuery('');
    setSearchResults(null);
    setError('');
  }, []);

  const handleApiError = useCallback((err) => {
    if (err?.status === 401) {
      onUnauthorizedRef.current?.();
      return;
    }
    setError(err?.message || 'Ошибка запроса');
  }, []);

  const refreshAccountsAndChats = useCallback(async () => {
    const epoch = sessionEpochRef.current;
    const [accList, chatList] = await Promise.all([
      api.listAccounts(),
      api.listChats(),
    ]);
    if (epoch !== sessionEpochRef.current) return [];
    setAccounts(accList);
    setAllChats(chatList);
    if (selectedChatIdRef.current) {
      const updated = chatList.find((c) => c.id === selectedChatIdRef.current);
      if (!updated) {
        setSelectedChat(null);
        setMessages([]);
        return accList;
      }
      setSelectedChat(updated);
      const msgs = await api.getMessages(selectedChatIdRef.current, 50);
      if (epoch !== sessionEpochRef.current) return [];
      setMessages([...msgs].reverse());
    }
    return accList;
  }, [sessionEpochRef]);

  // Initial load + account sync on auth
  useEffect(() => {
    if (!auth) return;
    const epoch = sessionEpochRef.current;

    refreshAccountsAndChats()
      .then((accList) => {
        if (epoch !== sessionEpochRef.current) return;
        if (syncedTokenRef.current === auth.token) return;
        syncedTokenRef.current = auth.token;
        const activeAccounts = (accList || []).filter((a) => a.status === 'ACTIVE');
        if (activeAccounts.length === 0) return;
        Promise.allSettled(activeAccounts.map((a) => api.syncAccount(a.id)))
          .then(() => {
            if (epoch !== sessionEpochRef.current) return;
            refreshAccountsAndChats().catch(() => {});
            setTimeout(() => {
              if (epoch !== sessionEpochRef.current) return;
              api.listChats().then((list) => {
                if (epoch !== sessionEpochRef.current) return;
                setAllChats(list);
                if (selectedChatIdRef.current) {
                  const updated = list.find((c) => c.id === selectedChatIdRef.current);
                  if (updated) setSelectedChat(updated);
                }
              }).catch(() => {});
            }, 5000);
          });
      })
      .catch((err) => {
        if (epoch === sessionEpochRef.current && err.status === 401) {
          onUnauthorizedRef.current?.();
        }
      });

    return () => {
      if (chatRefreshTimerRef.current) {
        clearTimeout(chatRefreshTimerRef.current);
        chatRefreshTimerRef.current = null;
      }
    };
  }, [auth, refreshAccountsAndChats, sessionEpochRef, syncedTokenRef]);

  // Load messages when selected chat changes
  const selectedChatFullySyncedRef = useRef(false);
  selectedChatFullySyncedRef.current = Boolean(selectedChat?.historyFullySynced);

  useEffect(() => {
    setAutoLoadBlocked(false);
    if (!selectedChat?.id) {
      setMessages([]);
      setHasMoreMessages(false);
      return;
    }
    let cancelled = false;
    api.getMessages(selectedChat.id, 50)
      .then((list) => {
        if (!cancelled) {
          setMessages([...list].reverse());
          setHasMoreMessages(list.length === 50 || !selectedChatFullySyncedRef.current);
        }
      })
      .catch((err) => {
        if (!cancelled) {
          handleApiError(err);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [selectedChat?.id, handleApiError]);

  // Auto-mark chat as read when visible
  useEffect(() => {
    if (!auth || !selectedChat?.id) return;
    const chatId = selectedChat.id;
    const latestIncoming = [...messages]
      .reverse()
      .find((m) => m.direction === 'INCOMING' && m.externalMessageId);
    const lastExtId = latestIncoming?.externalMessageId || null;

    let hasNewerByWatermark = false;
    if (lastExtId && /^\d+$/.test(lastExtId)) {
      if (!selectedChat.lastReadInboxExternalId) {
        hasNewerByWatermark = true;
      } else if (/^\d+$/.test(selectedChat.lastReadInboxExternalId)) {
        try {
          hasNewerByWatermark = BigInt(lastExtId) > BigInt(selectedChat.lastReadInboxExternalId);
        } catch {
          hasNewerByWatermark = false;
        }
      }
    }

    const hasUnread = (selectedChat.unreadCount || 0) > 0 || unreadChatIds.has(chatId) || hasNewerByWatermark;
    if (!hasUnread) return;

    let timer = null;
    const scheduleMarkRead = () => {
      if (document.visibilityState !== 'visible') return;
      if (timer) clearTimeout(timer);
      timer = setTimeout(() => {
        timer = null;
        if (document.visibilityState !== 'visible' || selectedChatIdRef.current !== chatId) {
          return;
        }
        api.markChatAsRead(chatId, lastExtId)
          .then(() => {
            setAllChats((prev) => prev.map((c) => (
              c.id === chatId
                ? { ...c, unreadCount: 0, lastReadInboxExternalId: lastExtId ?? c.lastReadInboxExternalId }
                : c
            )));
            setSelectedChat((prev) => (
              prev && prev.id === chatId
                ? { ...prev, unreadCount: 0, lastReadInboxExternalId: lastExtId ?? prev.lastReadInboxExternalId }
                : prev
            ));
            setUnreadChatIds((prev) => {
              if (!prev.has(chatId)) return prev;
              const next = new Set(prev);
              next.delete(chatId);
              return next;
            });
          })
          .catch(() => {});
      }, 1500);
    };

    scheduleMarkRead();
    document.addEventListener('visibilitychange', scheduleMarkRead);
    return () => {
      if (timer) clearTimeout(timer);
      document.removeEventListener('visibilitychange', scheduleMarkRead);
    };
  }, [auth, selectedChat?.id, selectedChat?.unreadCount, selectedChat?.lastReadInboxExternalId, unreadChatIds, messages]);

  const selectedChatAccount = selectedChat
    ? accounts.find((a) => a.id === selectedChat.accountId) || null
    : null;
  const rawRateLimitUntil = selectedChatAccount?.rateLimitUntil || null;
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

  // STOMP event handlers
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
                rateLimitUntil: evt.rateLimitUntil !== undefined ? evt.rateLimitUntil : acc.rateLimitUntil,
                rateLimitReason: evt.rateLimitReason !== undefined ? evt.rateLimitReason : acc.rateLimitReason,
              }
            : acc
        )
      );
      return;
    }
    api.listAccounts().then((list) => {
      if (epoch === sessionEpochRef.current) setAccounts(list);
    }).catch(() => {});
  }, [sessionEpochRef]);

  const handleStompPresence = useCallback((evt) => {
    if (!evt?.chatId) return;
    setAllChats((prev) =>
      prev.map((c) =>
        c.id === evt.chatId
          ? { ...c, presenceStatus: evt.presenceStatus, lastSeenAt: evt.lastSeenAt ?? c.lastSeenAt }
          : c
      )
    );
    setSelectedChat((prev) =>
      prev && prev.id === evt.chatId
        ? { ...prev, presenceStatus: evt.presenceStatus, lastSeenAt: evt.lastSeenAt ?? prev.lastSeenAt }
        : prev
    );
  }, []);

  const handleStompChatUpdate = useCallback((evt) => {
    if (!evt?.chatId) return;
    const patchChat = (c) => ({
      ...c,
      lastReadOutboxExternalId: evt.lastReadOutboxExternalId ?? c.lastReadOutboxExternalId,
      lastReadInboxExternalId: evt.lastReadInboxExternalId ?? c.lastReadInboxExternalId,
      unreadCount: evt.unreadCount !== undefined ? evt.unreadCount : c.unreadCount,
    });
    setAllChats((prev) => prev.map((c) => (c.id === evt.chatId ? patchChat(c) : c)));
    setSelectedChat((prev) => (prev && prev.id === evt.chatId ? patchChat(prev) : prev));
    if (evt.unreadCount !== undefined) {
      setUnreadChatIds((prev) => {
        const next = new Set(prev);
        if (evt.unreadCount > 0) {
          next.add(evt.chatId);
        } else {
          next.delete(evt.chatId);
        }
        return next;
      });
    }
  }, []);

  const handleStompMessage = useCallback((incoming) => {
    const epoch = sessionEpochRef.current;
    const rawPreview = incoming.deletedAt
      ? 'Сообщение удалено'
      : (incoming.body || incoming.subject || '').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
    const previewText = rawPreview || (incoming.attachments?.length ? 'Вложение' : '');
    const formattedPreview = previewText
      ? `${incoming.direction === 'OUTGOING' && !incoming.deletedAt ? 'Вы: ' : ''}${previewText.length > 90 ? `${previewText.slice(0, 89)}…` : previewText}`
      : null;

    if (incoming.chatId) {
      setAllChats((prev) =>
        prev.map((c) =>
          c.id === incoming.chatId
            ? {
                ...c,
                lastMessageAt: incoming.sentAt || c.lastMessageAt,
                lastMessagePreview: formattedPreview || c.lastMessagePreview,
              }
            : c
        )
      );
    }

    if (incoming.chatId === selectedChatIdRef.current) {
      setMessages((prev) =>
        prev.some((m) => m.id === incoming.id)
          ? prev.map((m) => (m.id === incoming.id ? incoming : m))
          : [...prev, incoming]
      );
    } else if (incoming.chatId && incoming.direction !== 'OUTGOING' && !incoming.deletedAt) {
      setUnreadChatIds((prev) => {
        if (prev.has(incoming.chatId)) return prev;
        const next = new Set(prev);
        next.add(incoming.chatId);
        return next;
      });
    }

    if (!chatRefreshTimerRef.current) {
      chatRefreshTimerRef.current = setTimeout(() => {
        chatRefreshTimerRef.current = null;
        if (epoch !== sessionEpochRef.current) return;
        api.listChats().then((list) => {
          if (epoch === sessionEpochRef.current) setAllChats(list);
        }).catch(() => {});
      }, 1200);
    }
  }, [sessionEpochRef]);

  const handleLoadOlder = useCallback(async () => {
    if (!selectedChat || isLoadingMore) return;
    const targetChatId = selectedChat.id;
    const targetFullySynced = Boolean(selectedChat.historyFullySynced);
    const acc = accounts.find((a) => a.id === selectedChat.accountId);
    if (acc?.rateLimitUntil && new Date(acc.rateLimitUntil) > new Date()) {
      return;
    }
    setIsLoadingMore(true);
    try {
      const oldest = messages[0];
      if (oldest?.sentAt) {
        const olderLocal = await api.getMessages(targetChatId, 50, oldest.sentAt);
        if (selectedChatIdRef.current !== targetChatId) return;
        if (olderLocal.length > 0) {
          const reversed = [...olderLocal].reverse();
          setMessages((prev) => {
            const existingIds = new Set(prev.map((m) => m.id));
            const uniqueOlder = reversed.filter((m) => !existingIds.has(m.id));
            return [...uniqueOlder, ...prev];
          });
          setHasMoreMessages(olderLocal.length === 50 || !targetFullySynced);
          return;
        }
      }

      if (targetFullySynced) {
        setHasMoreMessages(false);
        return;
      }

      const res = await api.loadChatHistory(targetChatId, 50);
      if (selectedChatIdRef.current !== targetChatId) return;
      if (res.status === 'RATE_LIMITED') {
        setAccounts((prev) =>
          prev.map((a) =>
            a.id === selectedChat.accountId
              ? { ...a, rateLimitUntil: res.rateLimitUntil }
              : a
          )
        );
        return;
      }
      if (res.status === 'ALREADY_SYNCED') {
        setSelectedChat((prev) => (prev?.id === targetChatId ? { ...prev, historyFullySynced: true } : prev));
        setAllChats((prev) => prev.map((c) => (c.id === targetChatId ? { ...c, historyFullySynced: true } : c)));
        setHasMoreMessages(false);
        return;
      }
      if (res.status === 'IN_PROGRESS') {
        setAutoLoadBlocked(true);
        return;
      }

      if (res.messages?.length > 0) {
        const sortedOlder = [...res.messages].sort((a, b) => new Date(a.sentAt) - new Date(b.sentAt));
        setMessages((prev) => {
          const existingIds = new Set(prev.map((m) => m.id));
          const uniqueOlder = sortedOlder.filter((m) => !existingIds.has(m.id));
          return [...uniqueOlder, ...prev];
        });
      }

      if (res.loadedCount === 0 && res.hasMore) {
        setAutoLoadBlocked(true);
      } else {
        setAutoLoadBlocked(false);
      }

      if (!res.hasMore) {
        setSelectedChat((prev) => (prev?.id === targetChatId ? { ...prev, historyFullySynced: true } : prev));
        setAllChats((prev) => prev.map((c) => (c.id === targetChatId ? { ...c, historyFullySynced: true } : c)));
      }
      setHasMoreMessages(Boolean(res.hasMore));
    } catch (err) {
      if (selectedChatIdRef.current === targetChatId) {
        handleApiError(err);
      }
    } finally {
      if (selectedChatIdRef.current === targetChatId) {
        setIsLoadingMore(false);
      }
    }
  }, [selectedChat, isLoadingMore, accounts, messages, handleApiError]);

  const handleSearch = useCallback(async (e) => {
    e.preventDefault();
    if (!searchQuery.trim()) {
      setSearchResults(null);
      return;
    }
    setError('');
    try {
      const res = await api.searchMessages(searchQuery.trim());
      setSearchResults(res);
    } catch (err) {
      handleApiError(err);
    }
  }, [searchQuery, handleApiError]);

  const sendMessageWithAttachments = useCallback(async ({ chatId, body, subject, replyToMessageId, files }) => {
    const sent = await api.sendMessage(chatId, {
      body,
      subject,
      replyToMessageId,
    });

    const uploaded = [];
    let uploadErrMessage = '';
    for (const file of files) {
      try {
        const att = await api.uploadFile(sent.id, file);
        uploaded.push(att);
      } catch (err) {
        if (err?.status === 401) throw err;
        if (!uploadErrMessage) {
          uploadErrMessage = `Сообщение отправлено, но не удалось загрузить ${file.name}: ${err?.message || 'ошибка загрузки'}`;
        }
      }
    }

    const enriched = uploaded.length > 0
      ? { ...sent, attachments: [...(sent.attachments || []), ...uploaded] }
      : sent;

    setMessages((prev) =>
      prev.some((m) => m.id === enriched.id)
        ? prev.map((m) => (m.id === enriched.id ? enriched : m))
        : [...prev, enriched]
    );

    return uploadErrMessage;
  }, []);

  const handleEditMessage = useCallback(async (msg, newBody) => {
    try {
      const updated = await api.editMessage(msg.id, newBody);
      setMessages((prev) => prev.map((m) => (m.id === updated.id ? updated : m)));
    } catch (err) {
      setError(err.message || 'Не удалось отредактировать сообщение');
      throw err;
    }
  }, []);

  const handleDeleteMessage = useCallback(async (msg, forEveryone) => {
    try {
      const deleted = await api.deleteMessage(msg.id, forEveryone);
      if (deleted) {
        setMessages((prev) => prev.map((m) => (m.id === deleted.id ? deleted : m)));
      }
    } catch (err) {
      setError(err.message || 'Не удалось удалить сообщение');
      throw err;
    }
  }, []);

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

  const handleForwardMessage = useCallback(async (messageId, targetChatId) => {
    try {
      await api.forwardMessage(messageId, targetChatId);
      await refreshAccountsAndChats();
    } catch (err) {
      if (err?.status === 401) {
        onUnauthorizedRef.current?.();
        return false;
      }
      throw err;
    }
    return true;
  }, [refreshAccountsAndChats]);

  const visibleChats = selectedAccountId
    ? allChats.filter((c) => c.accountId === selectedAccountId)
    : allChats;

  return {
    accounts,
    allChats,
    visibleChats,
    selectedAccountId,
    setSelectedAccountId,
    unreadChatIds,
    selectedChat,
    setSelectedChat,
    selectedChatAccount,
    activeRateLimitUntil,
    messages,
    hasMoreMessages,
    isLoadingMore,
    autoLoadBlocked,
    searchQuery,
    setSearchQuery,
    searchResults,
    setSearchResults,
    error,
    setError,
    resetChatsState,
    refreshAccountsAndChats,
    handleLoadOlder,
    handleSearch,
    sendMessageWithAttachments,
    handleEditMessage,
    handleDeleteMessage,
    handleChangeAccountPresence,
    handleForwardMessage,
    stompHandlers: {
      onAccountStatus: handleStompAccountStatus,
      onPresence: handleStompPresence,
      onChatUpdate: handleStompChatUpdate,
      onMessage: handleStompMessage,
    },
  };
}
