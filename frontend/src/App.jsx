import { useEffect, useRef, useState } from 'react';
import { ArrowLeft, MessageSquare, MessageSquareText, Hash, Mail, Search, UserRound } from 'lucide-react';
import { api, clearAuth, getSavedAuth } from './api.js';
import { createStompClient } from './stomp.js';
import AuthView from './components/AuthView.jsx';
import AccountsModal from './components/AccountsModal.jsx';
import ForwardModal from './components/ForwardModal.jsx';
import TopBar from './components/TopBar.jsx';
import AccountRail from './components/AccountRail.jsx';
import ChatSidebar from './components/ChatSidebar.jsx';
import MessageList, { resolveSenderName } from './components/MessageList.jsx';
import MessageComposer from './components/MessageComposer.jsx';
import ThreadPanel from './components/ThreadPanel.jsx';
import { TooltipProvider } from './components/ui/tooltip.jsx';
import { Badge, providerBadgeVariant } from './components/ui/badge.jsx';
import { Button } from './components/ui/button.jsx';
import { Avatar } from './components/ui/avatar.jsx';

function formatPresenceLabel(status, lastSeenAt) {
  if (!status || status === 'UNKNOWN') return null;
  if (status === 'ONLINE') return 'онлайн';
  if (status === 'AWAY') return 'отошёл';
  if (status === 'DND') return 'не беспокоить';
  if (status === 'RECENTLY') return 'недавно в сети';
  if (status === 'OFFLINE') {
    if (lastSeenAt) {
      const d = new Date(lastSeenAt);
      return `был(а) в сети ${d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}`;
    }
    return 'не в сети';
  }
  return null;
}

export default function App() {
  const [auth, setAuth] = useState(() => getSavedAuth());
  const [theme, setTheme] = useState(() => localStorage.getItem('mm_theme') || 'dark');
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
  const [draftBody, setDraftBody] = useState('');
  const [draftSubject, setDraftSubject] = useState('');
  const [draftAttachments, setDraftAttachments] = useState([]);
  const [isSending, setIsSending] = useState(false);
  const [sendError, setSendError] = useState('');
  const [threadDraftBody, setThreadDraftBody] = useState('');
  const [threadDraftAttachments, setThreadDraftAttachments] = useState([]);
  const [isThreadSending, setIsThreadSending] = useState(false);
  const [threadSendError, setThreadSendError] = useState('');
  const [showAccounts, setShowAccounts] = useState(false);
  const [forwardingMsg, setForwardingMsg] = useState(null);
  const [replyingTo, setReplyingTo] = useState(null);
  const [activeThread, setActiveThread] = useState(null);
  const [inspectorOpen, setInspectorOpen] = useState(false);
  const [inspectorTab, setInspectorTab] = useState('THREAD');
  const [wsConnected, setWsConnected] = useState(false);
  const [error, setError] = useState('');

  const selectedChatIdRef = useRef(null);
  selectedChatIdRef.current = selectedChat?.id ?? null;
  const syncedTokenRef = useRef(null);
  const sessionEpochRef = useRef(0);
  const chatRefreshTimerRef = useRef(null);

  useEffect(() => {
    const root = document.documentElement;
    if (theme === 'dark') {
      root.classList.add('dark');
    } else {
      root.classList.remove('dark');
    }
    localStorage.setItem('mm_theme', theme);
  }, [theme]);

  const visibleChats = selectedAccountId
    ? allChats.filter((c) => c.accountId === selectedAccountId)
    : allChats;

  function handleSelectChat(chat) {
    setSelectedChat(chat);
  }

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

  async function handleEditMessage(msg, newBody) {
    try {
      const updated = await api.editMessage(msg.id, newBody);
      setMessages((prev) => prev.map((m) => (m.id === updated.id ? updated : m)));
    } catch (err) {
      setError(err.message || 'Не удалось отредактировать сообщение');
      throw err;
    }
  }

  async function handleDeleteMessage(msg, forEveryone) {
    try {
      const deleted = await api.deleteMessage(msg.id, forEveryone);
      if (deleted) {
        setMessages((prev) => prev.map((m) => (m.id === deleted.id ? deleted : m)));
      }
    } catch (err) {
      setError(err.message || 'Не удалось удалить сообщение');
      throw err;
    }
  }

  function handleLogout() {
    sessionEpochRef.current += 1;
    if (chatRefreshTimerRef.current) {
      clearTimeout(chatRefreshTimerRef.current);
      chatRefreshTimerRef.current = null;
    }
    syncedTokenRef.current = null;
    clearAuth();
    setAuth(null);
    setAccounts([]);
    setAllChats([]);
    setSelectedAccountId(null);
    setUnreadChatIds(new Set());
    setSelectedChat(null);
    setMessages([]);
    setSearchQuery('');
    setSearchResults(null);
    setDraftBody('');
    setDraftSubject('');
    setDraftAttachments([]);
    setIsSending(false);
    setSendError('');
    setThreadDraftBody('');
    setThreadDraftAttachments([]);
    setIsThreadSending(false);
    setThreadSendError('');
    setReplyingTo(null);
    setActiveThread(null);
    setInspectorOpen(false);
    setInspectorTab('THREAD');
    setShowAccounts(false);
    setForwardingMsg(null);
    setWsConnected(false);
    setError('');
  }

  function handleApiError(err) {
    if (err?.status === 401) {
      handleLogout();
      return;
    }
    setError(err?.message || 'Ошибка запроса');
  }

  async function refreshAccountsAndChats() {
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
        setActiveThread(null);
        setReplyingTo(null);
        return accList;
      }
      setSelectedChat(updated);
      const msgs = await api.getMessages(selectedChatIdRef.current, 50);
      if (epoch !== sessionEpochRef.current) return [];
      setMessages([...msgs].reverse());
    }
    return accList;
  }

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
          handleLogout();
        }
      });

    const stomp = createStompClient(auth.token, {
      onConnectChange: setWsConnected,
      onAuthError: handleLogout,
      onAccountStatus: (evt) => {
        if (epoch !== sessionEpochRef.current) return;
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
      },
      onPresence: (evt) => {
        if (epoch !== sessionEpochRef.current || !evt?.chatId) return;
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
      },
      onChatUpdate: (evt) => {
        if (epoch !== sessionEpochRef.current || !evt?.chatId) return;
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
      },
      onMessage: (incoming) => {
        if (epoch !== sessionEpochRef.current) return;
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
      },
    });

    return () => {
      stomp.deactivate();
      if (chatRefreshTimerRef.current) {
        clearTimeout(chatRefreshTimerRef.current);
        chatRefreshTimerRef.current = null;
      }
    };
  }, [auth]);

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

  useEffect(() => {
    setReplyingTo(null);
    setActiveThread(null);
    setDraftAttachments([]);
    setSendError('');
    setThreadDraftBody('');
    setThreadDraftAttachments([]);
    setThreadSendError('');
    setDraftSubject('');
    setAutoLoadBlocked(false);
    if (!selectedChat) {
      setMessages([]);
      setHasMoreMessages(false);
      return;
    }
    let cancelled = false;
    api.getMessages(selectedChat.id, 50)
      .then((list) => {
        if (!cancelled) {
          setMessages([...list].reverse());
          setHasMoreMessages(list.length === 50 || !selectedChat.historyFullySynced);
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
  }, [selectedChat?.id]);

  async function handleLoadOlder() {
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
  }

  async function handleSearch(e) {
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
  }

  async function sendMessageWithAttachments({ chatId, body, subject, replyToMessageId, files }) {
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
  }

  async function handleSend(e) {
    e.preventDefault();
    if (!selectedChat || !draftBody.trim() || isSending) return;
    setError('');
    setSendError('');
    setIsSending(true);
    try {
      const body = draftBody.trim();
      const subject =
        selectedChat.type === 'EMAIL_THREAD'
          ? draftSubject.trim() || replyingTo?.subject || null
          : null;
      const replyToMessageId = replyingTo?.id ?? null;
      const uploadErr = await sendMessageWithAttachments({
        chatId: selectedChat.id,
        body,
        subject,
        replyToMessageId,
        files: draftAttachments,
      });
      setDraftBody('');
      setDraftSubject('');
      setDraftAttachments([]);
      setReplyingTo(null);
      if (uploadErr) {
        setSendError(uploadErr);
      }
    } catch (err) {
      if (err?.status === 401) {
        handleLogout();
      } else {
        setSendError(err?.message || 'Ошибка отправки сообщения');
      }
    } finally {
      setIsSending(false);
    }
  }

  async function handleThreadSend(e) {
    e.preventDefault();
    if (!selectedChat || !activeThread || !threadDraftBody.trim() || isThreadSending) return;
    setError('');
    setThreadSendError('');
    setIsThreadSending(true);
    try {
      const body = threadDraftBody.trim();
      const subject =
        selectedChat.type === 'EMAIL_THREAD' ? activeThread.subject || null : null;
      const uploadErr = await sendMessageWithAttachments({
        chatId: selectedChat.id,
        body,
        subject,
        replyToMessageId: activeThread.id,
        files: threadDraftAttachments,
      });
      setThreadDraftBody('');
      setThreadDraftAttachments([]);
      if (uploadErr) {
        setThreadSendError(uploadErr);
      }
    } catch (err) {
      if (err?.status === 401) {
        handleLogout();
      } else {
        setThreadSendError(err?.message || 'Ошибка отправки ответа');
      }
    } finally {
      setIsThreadSending(false);
    }
  }

  async function handleChangeAccountPresence(accountId, presenceMode, status = null) {
    try {
      const updated = await api.updateAccountPresence(accountId, presenceMode, status);
      if (updated) {
        setAccounts((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
      }
    } catch (err) {
      if (err?.status === 401) {
        handleLogout();
      }
    }
  }

  async function handleForward(targetChatId) {
    if (!forwardingMsg) return;
    try {
      await api.forwardMessage(forwardingMsg.id, targetChatId);
      await refreshAccountsAndChats();
      setForwardingMsg(null);
    } catch (err) {
      if (err?.status === 401) {
        handleLogout();
        return;
      }
      throw err;
    }
  }

  if (!auth) {
    return <AuthView onAuthenticated={setAuth} />;
  }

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
  const selectedPresenceLabel = selectedChat
    ? formatPresenceLabel(selectedChat.presenceStatus, selectedChat.lastSeenAt)
    : null;

  return (
    <TooltipProvider>
      <div className="h-dvh flex flex-col glass-backdrop text-foreground overflow-hidden">
        <TopBar
          user={auth.user}
          wsConnected={wsConnected}
          accountsCount={accounts.length}
          theme={theme}
          onToggleTheme={() => setTheme((t) => (t === 'dark' ? 'light' : 'dark'))}
          onOpenAccounts={() => setShowAccounts(true)}
          onLogout={handleLogout}
        />

        <div className="flex-1 flex min-h-0 overflow-hidden gap-3 p-3 sm:p-4 pt-2.5 sm:pt-3">
          <AccountRail
            accounts={accounts}
            selectedAccountId={selectedAccountId}
            onSelectAccount={setSelectedAccountId}
            onOpenAccounts={() => setShowAccounts(true)}
            onChangePresence={handleChangeAccountPresence}
            className={selectedChat ? 'hidden sm:flex' : 'flex'}
          />

          <ChatSidebar
            chats={visibleChats}
            selectedChatId={selectedChat?.id}
            onSelectChat={handleSelectChat}
            unreadChatIds={unreadChatIds}
            searchQuery={searchQuery}
            onSearchQueryChange={(val) => {
              setSearchQuery(val);
              if (!val) setSearchResults(null);
            }}
            onSearchSubmit={handleSearch}
            searchResults={searchResults}
            onSelectSearchResult={(m) => {
              const target = allChats.find((c) => c.id === m.chatId);
              if (target) handleSelectChat(target);
              setSearchResults(null);
            }}
            onClearSearch={() => {
              setSearchResults(null);
              setSearchQuery('');
            }}
            onOpenAccounts={() => setShowAccounts(true)}
            accountsCount={accounts.length}
            className={selectedChat ? 'hidden md:flex' : 'flex'}
          />

          {/* Main Chat Pane */}
          <main
            className={`flex-1 flex-col glass-panel rounded-3xl min-w-0 overflow-hidden ${
              selectedChat ? (inspectorOpen ? 'hidden lg:flex' : 'flex') : 'hidden md:flex'
            }`}
          >
            {selectedChat ? (
              <>
                <header className="h-14 border-b border-border px-4 flex items-center justify-between shrink-0 bg-muted/20">
                  <div className="flex items-center gap-2.5 min-w-0">
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      onClick={() => setSelectedChat(null)}
                      className="md:hidden shrink-0 rounded-full"
                      title="К списку чатов"
                    >
                      <ArrowLeft className="h-4 w-4" strokeWidth={1.75} />
                    </Button>
                    <button
                      type="button"
                      onClick={() => {
                        setInspectorTab('PROFILE');
                        setInspectorOpen(true);
                      }}
                      className="flex items-center gap-2.5 min-w-0 text-left hover:opacity-90 transition cursor-pointer"
                    >
                      {selectedChat.type === 'PRIVATE' || selectedChat.avatarUrl ? (
                        <Avatar
                          name={selectedChat.title}
                          src={selectedChat.avatarUrl}
                          status={selectedChat.type === 'PRIVATE' ? selectedChat.presenceStatus : null}
                          size="sm"
                        />
                      ) : selectedChat.type === 'EMAIL_THREAD' ? (
                        <div className="h-8 w-8 rounded-full bg-amber-500/15 border border-amber-400/25 flex items-center justify-center shrink-0">
                          <Mail className="h-4 w-4 text-amber-400" strokeWidth={1.75} />
                        </div>
                      ) : (
                        <div className="h-8 w-8 rounded-full bg-indigo-500/15 border border-indigo-400/25 flex items-center justify-center shrink-0">
                          <Hash className="h-4 w-4 text-indigo-400" strokeWidth={1.75} />
                        </div>
                      )}
                      <div className="min-w-0">
                        <div className="flex items-center gap-2">
                          <h2 className="text-sm font-semibold text-foreground truncate">
                            {selectedChat.title}
                          </h2>
                          <Badge variant={providerBadgeVariant(selectedChat.provider)}>
                            {selectedChat.provider}
                          </Badge>
                        </div>
                        {selectedChat.type === 'PRIVATE' && selectedPresenceLabel ? (
                          <p className="text-[11px] text-emerald-400 tabular-nums">
                            {selectedPresenceLabel}
                          </p>
                        ) : (
                          <p className="hidden sm:block text-[11px] text-muted-foreground">
                            {selectedChat.type}
                          </p>
                        )}
                      </div>
                    </button>
                  </div>

                  <div className="flex items-center gap-1.5">
                    {error && <span className="text-xs text-destructive mr-1">{error}</span>}
                    <Button
                      variant={inspectorOpen && inspectorTab === 'THREAD' ? 'secondary' : 'ghost'}
                      size="icon-sm"
                      className="rounded-full"
                      onClick={() => {
                        if (inspectorOpen && inspectorTab === 'THREAD') {
                          setInspectorOpen(false);
                        } else {
                          if (!activeThread && messages.length > 0) {
                            const last = messages[messages.length - 1];
                            const root = last.threadRootExternalId
                              ? messages.find((m) => m.externalMessageId === last.threadRootExternalId) || last
                              : last;
                            setActiveThread(root);
                          }
                          setInspectorTab('THREAD');
                          setInspectorOpen(true);
                        }
                      }}
                      title="Панель треда"
                    >
                      <MessageSquareText className="h-4 w-4" strokeWidth={1.75} />
                    </Button>
                    <Button
                      variant={inspectorOpen && inspectorTab === 'PROFILE' ? 'secondary' : 'ghost'}
                      size="icon-sm"
                      className="rounded-full"
                      onClick={() => {
                        if (inspectorOpen && inspectorTab === 'PROFILE') {
                          setInspectorOpen(false);
                        } else {
                          setInspectorTab('PROFILE');
                          setInspectorOpen(true);
                        }
                      }}
                      title="Профиль чата"
                    >
                      <UserRound className="h-4 w-4" strokeWidth={1.75} />
                    </Button>
                  </div>
                </header>

                {activeRateLimitUntil && (
                  <div className="px-4 py-1.5 bg-amber-500/15 border-b border-amber-400/25 text-xs text-amber-200 flex items-center justify-between gap-2">
                    <span>
                      Ограничение запросов провайдера {selectedChat.provider}: подгрузка истории на паузе до{' '}
                      <strong className="tabular-nums">
                        {new Date(activeRateLimitUntil).toLocaleTimeString([], {
                          hour: '2-digit',
                          minute: '2-digit',
                          second: '2-digit',
                        })}
                      </strong>
                    </span>
                  </div>
                )}

                <MessageList
                  chatId={selectedChat.id}
                  messages={messages}
                  hasMore={hasMoreMessages}
                  isLoadingMore={isLoadingMore}
                  historyFullySynced={Boolean(selectedChat.historyFullySynced)}
                  rateLimitUntil={activeRateLimitUntil}
                  autoLoadBlocked={autoLoadBlocked}
                  onLoadMore={handleLoadOlder}
                  chatTitle={selectedChat.title}
                  chatType={selectedChat.type}
                  chatAvatarUrl={selectedChat.avatarUrl}
                  currentUsername={auth.user.username}
                  onReply={setReplyingTo}
                  onOpenThread={(msg) => {
                    setActiveThread(msg);
                    setInspectorTab('THREAD');
                    setInspectorOpen(true);
                  }}
                  onForward={setForwardingMsg}
                  onEditMessage={handleEditMessage}
                  onDeleteMessage={handleDeleteMessage}
                  supportsEdit={Boolean(selectedChat.supportsEdit)}
                  supportsDelete={Boolean(selectedChat.supportsDelete)}
                  supportsRevokeForEveryone={Boolean(selectedChat.supportsRevokeForEveryone)}
                  supportsOutgoingReadReceipts={Boolean(selectedChat.supportsOutgoingReadReceipts)}
                  lastReadOutboxExternalId={selectedChat.lastReadOutboxExternalId}
                  onAuthError={handleLogout}
                  activeThreadId={activeThread?.id}
                />

                <MessageComposer
                  value={draftBody}
                  onChange={setDraftBody}
                  onSubmit={handleSend}
                  placeholder={`Сообщение в ${selectedChat.title}...`}
                  replyingTo={replyingTo}
                  replyingToName={
                    replyingTo
                      ? resolveSenderName(
                          replyingTo,
                          selectedChat.title,
                          selectedChat.type,
                          auth.user.username
                        )
                      : ''
                  }
                  onCancelReply={() => setReplyingTo(null)}
                  showSubject={selectedChat.type === 'EMAIL_THREAD'}
                  subject={draftSubject}
                  onSubjectChange={setDraftSubject}
                  attachments={draftAttachments}
                  onAttachmentsChange={setDraftAttachments}
                  isSending={isSending}
                  sendError={sendError}
                />
              </>
            ) : (
              <div className="flex-1 flex flex-col items-center justify-center text-muted-foreground gap-3 px-4">
                <div className="h-14 w-14 rounded-3xl bg-muted/60 border border-border flex items-center justify-center">
                  <MessageSquare className="h-7 w-7 text-muted-foreground/70" />
                </div>
                <div className="text-center space-y-1">
                  <p className="text-sm font-semibold text-foreground">
                    Выберите канал или диалог
                  </p>
                  <p className="text-xs text-muted-foreground">
                    Все сообщения из Telegram, Mattermost и Email в одном окне
                  </p>
                </div>
                {accounts.length === 0 && (
                  <Button size="sm" className="rounded-full" onClick={() => setShowAccounts(true)}>
                    Подключить первый аккаунт
                  </Button>
                )}
              </div>
            )}
          </main>

          {/* Right Inspector Panel (Тред | Профиль) */}
          <ThreadPanel
            isOpen={inspectorOpen}
            activeTab={inspectorTab}
            onTabChange={setInspectorTab}
            rootMessage={activeThread}
            chat={selectedChat}
            account={selectedChatAccount}
            allMessages={messages}
            currentUsername={auth.user.username}
            presenceLabel={selectedPresenceLabel}
            draftBody={threadDraftBody}
            onDraftChange={setThreadDraftBody}
            draftAttachments={threadDraftAttachments}
            onDraftAttachmentsChange={setThreadDraftAttachments}
            isSending={isThreadSending}
            sendError={threadSendError}
            onSendReply={handleThreadSend}
            onAuthError={handleLogout}
            onClose={() => {
              setInspectorOpen(false);
              setActiveThread(null);
            }}
          />
        </div>

        {showAccounts && (
          <AccountsModal
            open={showAccounts}
            accounts={accounts}
            onClose={() => setShowAccounts(false)}
            onChanged={() => refreshAccountsAndChats()}
            onAuthError={handleLogout}
          />
        )}

        <ForwardModal
          message={forwardingMsg}
          chats={allChats}
          onClose={() => setForwardingMsg(null)}
          onForward={handleForward}
        />
      </div>
    </TooltipProvider>
  );
}
