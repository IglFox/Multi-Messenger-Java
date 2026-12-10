import { useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api.js';
import { formatMessagePreview } from '../lib/format.js';
import { useAccounts } from './useAccounts.js';
import { useChatSearch } from './useChatSearch.js';

function isSameMessage(a, b) {
  if (a.id && b.id && a.id === b.id) return true;
  if (a.externalMessageId && b.externalMessageId && a.externalMessageId === b.externalMessageId) {
    return true;
  }
  return false;
}

function upsertMessage(prev, incoming) {
  if (prev.some((m) => isSameMessage(m, incoming))) {
    return prev.map((m) => (isSameMessage(m, incoming) ? incoming : m));
  }
  return [...prev, incoming];
}

function prependUniqueMessages(prev, olderList) {
  const existingIds = new Set(prev.map((m) => m.id).filter(Boolean));
  const existingExtIds = new Set(prev.map((m) => m.externalMessageId).filter(Boolean));
  const uniqueOlder = olderList.filter((m) => {
    if (m.id && existingIds.has(m.id)) return false;
    if (m.externalMessageId && existingExtIds.has(m.externalMessageId)) return false;
    return true;
  });
  return [...uniqueOlder, ...prev];
}

function sortChatsByLastMessage(chats) {
  return [...chats].sort((a, b) => {
    const ta = a.lastMessageAt ? new Date(a.lastMessageAt).getTime() : 0;
    const tb = b.lastMessageAt ? new Date(b.lastMessageAt).getTime() : 0;
    return tb - ta;
  });
}

export function useChats({ auth, sessionEpochRef, syncedTokenRef, onUnauthorized }) {
  const [allChats, setAllChats] = useState([]);
  const [unreadChatIds, setUnreadChatIds] = useState(() => new Set());
  const [selectedChat, setSelectedChat] = useState(null);
  const [messages, setMessages] = useState([]);
  const [hasMoreMessages, setHasMoreMessages] = useState(false);
  const [isLoadingMore, setIsLoadingMore] = useState(false);
  const [autoLoadBlocked, setAutoLoadBlocked] = useState(false);
  const [error, setError] = useState('');

  const selectedChatIdRef = useRef(null);
  selectedChatIdRef.current = selectedChat?.id ?? null;
  const messagesRef = useRef(messages);
  messagesRef.current = messages;
  const chatRefreshTimerRef = useRef(null);
  const onUnauthorizedRef = useRef(onUnauthorized);
  onUnauthorizedRef.current = onUnauthorized;

  const handleApiError = useCallback((err) => {
    if (err?.status === 401) {
      onUnauthorizedRef.current?.();
      return;
    }
    setError(err?.message || 'Ошибка запроса');
  }, []);

  const {
    accounts,
    setAccounts,
    selectedAccountId,
    setSelectedAccountId,
    activeAccount: selectedChatAccount,
    activeRateLimitUntil,
    resetAccountsState,
    setAccountRateLimit,
    handleStompAccountStatus,
    handleChangeAccountPresence,
  } = useAccounts({
    sessionEpochRef,
    onUnauthorized,
    activeAccountId: selectedChat?.accountId ?? null,
  });

  const accountsRef = useRef(accounts);
  accountsRef.current = accounts;

  const {
    searchQuery,
    setSearchQuery,
    searchResults,
    setSearchResults,
    handleSearch,
    resetSearchState,
  } = useChatSearch({
    onError: setError,
    onApiError: handleApiError,
  });

  const resetChatsState = useCallback(() => {
    if (chatRefreshTimerRef.current) {
      clearTimeout(chatRefreshTimerRef.current);
      chatRefreshTimerRef.current = null;
    }
    resetAccountsState();
    resetSearchState();
    setAllChats([]);
    setUnreadChatIds(new Set());
    setSelectedChat(null);
    setMessages([]);
    setHasMoreMessages(false);
    setIsLoadingMore(false);
    setAutoLoadBlocked(false);
    setError('');
  }, [resetAccountsState, resetSearchState]);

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
  }, [sessionEpochRef, setAccounts]);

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
    const formattedPreview = formatMessagePreview(incoming);

    if (incoming.chatId) {
      setAllChats((prev) =>
        sortChatsByLastMessage(
          prev.map((c) =>
            c.id === incoming.chatId
              ? {
                  ...c,
                  lastMessageAt: incoming.sentAt || c.lastMessageAt,
                  lastMessagePreview: formattedPreview || c.lastMessagePreview,
                }
              : c
          )
        )
      );
    }

    if (incoming.chatId === selectedChatIdRef.current) {
      setMessages((prev) => upsertMessage(prev, incoming));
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
    const acc = accountsRef.current.find((a) => a.id === selectedChat.accountId);
    if (acc?.rateLimitUntil && new Date(acc.rateLimitUntil) > new Date()) {
      return;
    }
    setIsLoadingMore(true);
    try {
      const oldest = messagesRef.current[0];
      if (oldest?.sentAt) {
        const olderLocal = await api.getMessages(targetChatId, 50, oldest.sentAt);
        if (selectedChatIdRef.current !== targetChatId) return;
        if (olderLocal.length > 0) {
          const reversed = [...olderLocal].reverse();
          setMessages((prev) => prependUniqueMessages(prev, reversed));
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
        setAccountRateLimit(selectedChat.accountId, res.rateLimitUntil);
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
        setMessages((prev) => prependUniqueMessages(prev, sortedOlder));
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
  }, [selectedChat, isLoadingMore, handleApiError, setAccountRateLimit]);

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

    setMessages((prev) => upsertMessage(prev, enriched));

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
