import { useEffect, useRef, useState } from 'react';
import { MessageSquare, MessageSquareText, Hash, Mail } from 'lucide-react';
import { api, clearAuth, getSavedAuth } from './api.js';
import { createStompClient } from './stomp.js';
import AuthView from './components/AuthView.jsx';
import AccountsModal from './components/AccountsModal.jsx';
import ForwardModal from './components/ForwardModal.jsx';
import TopBar from './components/TopBar.jsx';
import ChatSidebar from './components/ChatSidebar.jsx';
import MessageList, { resolveSenderName } from './components/MessageList.jsx';
import MessageComposer from './components/MessageComposer.jsx';
import ThreadPanel from './components/ThreadPanel.jsx';
import { TooltipProvider } from './components/ui/tooltip.jsx';
import { Badge, providerBadgeVariant } from './components/ui/badge.jsx';
import { Button } from './components/ui/button.jsx';

export default function App() {
  const [auth, setAuth] = useState(() => getSavedAuth());
  const [theme, setTheme] = useState(() => localStorage.getItem('mm_theme') || 'light');
  const [accounts, setAccounts] = useState([]);
  const [allChats, setAllChats] = useState([]);
  const [providerFilter, setProviderFilter] = useState(null);
  const [selectedChat, setSelectedChat] = useState(null);
  const [messages, setMessages] = useState([]);
  const [searchQuery, setSearchQuery] = useState('');
  const [searchResults, setSearchResults] = useState(null);
  const [draftBody, setDraftBody] = useState('');
  const [draftSubject, setDraftSubject] = useState('');
  const [threadDraftBody, setThreadDraftBody] = useState('');
  const [showAccounts, setShowAccounts] = useState(false);
  const [forwardingMsg, setForwardingMsg] = useState(null);
  const [replyingTo, setReplyingTo] = useState(null);
  const [activeThread, setActiveThread] = useState(null);
  const [wsConnected, setWsConnected] = useState(false);
  const [error, setError] = useState('');

  const selectedChatIdRef = useRef(null);
  selectedChatIdRef.current = selectedChat?.id ?? null;

  useEffect(() => {
    const root = document.documentElement;
    if (theme === 'dark') {
      root.classList.add('dark');
    } else {
      root.classList.remove('dark');
    }
    localStorage.setItem('mm_theme', theme);
  }, [theme]);

  const visibleChats = providerFilter
    ? allChats.filter((c) => c.provider === providerFilter)
    : allChats;

  function handleLogout() {
    clearAuth();
    setAuth(null);
    setAccounts([]);
    setAllChats([]);
    setProviderFilter(null);
    setSelectedChat(null);
    setMessages([]);
    setSearchQuery('');
    setSearchResults(null);
    setDraftBody('');
    setDraftSubject('');
    setThreadDraftBody('');
    setReplyingTo(null);
    setActiveThread(null);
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
    const [accList, chatList] = await Promise.all([
      api.listAccounts(),
      api.listChats(),
    ]);
    setAccounts(accList);
    setAllChats(chatList);
    if (selectedChatIdRef.current) {
      const stillExists = chatList.some((c) => c.id === selectedChatIdRef.current);
      if (!stillExists) {
        setSelectedChat(null);
        setMessages([]);
        setActiveThread(null);
        setReplyingTo(null);
        return;
      }
      const msgs = await api.getMessages(selectedChatIdRef.current, 50);
      setMessages([...msgs].reverse());
    }
  }

  useEffect(() => {
    if (!auth) return;

    refreshAccountsAndChats().catch((err) => {
      if (err.status === 401) {
        handleLogout();
      }
    });

    const stomp = createStompClient(auth.token, {
      onConnectChange: setWsConnected,
      onAuthError: handleLogout,
      onAccountStatus: () => {
        api.listAccounts().then(setAccounts).catch(() => {});
      },
      onMessage: (incoming) => {
        if (incoming.chatId === selectedChatIdRef.current) {
          setMessages((prev) =>
            prev.some((m) => m.id === incoming.id) ? prev : [...prev, incoming]
          );
        }
        api.listChats().then(setAllChats).catch(() => {});
      },
    });

    return () => stomp.deactivate();
  }, [auth]);

  useEffect(() => {
    setReplyingTo(null);
    setActiveThread(null);
    setThreadDraftBody('');
    setDraftSubject('');
    if (!selectedChat) {
      setMessages([]);
      return;
    }
    let cancelled = false;
    api.getMessages(selectedChat.id, 50)
      .then((list) => {
        if (!cancelled) {
          setMessages([...list].reverse());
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

  async function handleSend(e) {
    e.preventDefault();
    if (!selectedChat || !draftBody.trim()) return;
    setError('');
    try {
      const body = draftBody.trim();
      const subject =
        selectedChat.type === 'EMAIL_THREAD'
          ? draftSubject.trim() || replyingTo?.subject || null
          : null;
      const replyToMessageId = replyingTo?.id ?? null;
      const sent = await api.sendMessage(selectedChat.id, {
        body,
        subject,
        replyToMessageId,
      });
      setDraftBody('');
      setDraftSubject('');
      setReplyingTo(null);
      setMessages((prev) => (prev.some((m) => m.id === sent.id) ? prev : [...prev, sent]));
    } catch (err) {
      handleApiError(err);
    }
  }

  async function handleThreadSend(e) {
    e.preventDefault();
    if (!selectedChat || !activeThread || !threadDraftBody.trim()) return;
    setError('');
    try {
      const body = threadDraftBody.trim();
      const subject =
        selectedChat.type === 'EMAIL_THREAD' ? activeThread.subject || null : null;
      const sent = await api.sendMessage(selectedChat.id, {
        body,
        subject,
        replyToMessageId: activeThread.id,
      });
      setThreadDraftBody('');
      setMessages((prev) => (prev.some((m) => m.id === sent.id) ? prev : [...prev, sent]));
    } catch (err) {
      handleApiError(err);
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

  return (
    <TooltipProvider>
      <div className="h-screen flex flex-col bg-background text-foreground overflow-hidden">
        <TopBar
          user={auth.user}
          wsConnected={wsConnected}
          accountsCount={accounts.length}
          theme={theme}
          onToggleTheme={() => setTheme((t) => (t === 'dark' ? 'light' : 'dark'))}
          searchQuery={searchQuery}
          onSearchQueryChange={(val) => {
            setSearchQuery(val);
            if (!val) setSearchResults(null);
          }}
          onSearchSubmit={handleSearch}
          searchResults={searchResults}
          onSelectSearchResult={(m) => {
            const target = allChats.find((c) => c.id === m.chatId);
            if (target) setSelectedChat(target);
            setSearchResults(null);
          }}
          onClearSearch={() => {
            setSearchResults(null);
            setSearchQuery('');
          }}
          onOpenAccounts={() => setShowAccounts(true)}
          onLogout={handleLogout}
        />

        <div className="flex-1 flex min-h-0 overflow-hidden">
          <ChatSidebar
            chats={visibleChats}
            selectedChatId={selectedChat?.id}
            onSelectChat={setSelectedChat}
            providerFilter={providerFilter}
            onProviderFilterChange={setProviderFilter}
            onOpenAccounts={() => setShowAccounts(true)}
            accountsCount={accounts.length}
          />

          {/* Main Chat Pane */}
          <main className="flex-1 flex flex-col bg-background min-w-0">
            {selectedChat ? (
              <>
                <header className="h-13 border-b border-border px-5 flex items-center justify-between shrink-0 bg-card">
                  <div className="flex items-center gap-2.5 min-w-0">
                    {selectedChat.type === 'EMAIL_THREAD' ? (
                      <Mail className="h-4 w-4 text-muted-foreground shrink-0" />
                    ) : (
                      <Hash className="h-4 w-4 text-muted-foreground shrink-0" />
                    )}
                    <h2 className="text-sm font-bold text-foreground truncate">
                      {selectedChat.title}
                    </h2>
                    <Badge variant={providerBadgeVariant(selectedChat.provider)}>
                      {selectedChat.provider}
                    </Badge>
                    <span className="hidden sm:inline text-[11px] text-muted-foreground">
                      {selectedChat.type}
                    </span>
                  </div>

                  <div className="flex items-center gap-2">
                    {error && <span className="text-xs text-destructive">{error}</span>}
                    <Button
                      variant={activeThread ? 'secondary' : 'ghost'}
                      size="icon-sm"
                      onClick={() => {
                        if (activeThread) {
                          setActiveThread(null);
                        } else if (messages.length > 0) {
                          const last = messages[messages.length - 1];
                          const root = last.threadRootExternalId
                            ? messages.find((m) => m.externalMessageId === last.threadRootExternalId) || last
                            : last;
                          setActiveThread(root);
                        }
                      }}
                      title="Панель треда"
                    >
                      <MessageSquareText className="h-4 w-4" />
                    </Button>
                  </div>
                </header>

                <MessageList
                  chatId={selectedChat.id}
                  messages={messages}
                  chatTitle={selectedChat.title}
                  chatType={selectedChat.type}
                  currentUsername={auth.user.username}
                  onReply={setReplyingTo}
                  onOpenThread={setActiveThread}
                  onForward={setForwardingMsg}
                  activeThreadId={activeThread?.id}
                />

                <MessageComposer
                  value={draftBody}
                  onChange={setDraftBody}
                  onSubmit={handleSend}
                  placeholder={`Написать в ${selectedChat.title}...`}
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
                />
              </>
            ) : (
              <div className="flex-1 flex flex-col items-center justify-center text-muted-foreground gap-3 px-4">
                <div className="h-14 w-14 rounded-2xl bg-muted flex items-center justify-center">
                  <MessageSquare className="h-7 w-7 text-muted-foreground/60" />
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
                  <Button size="sm" onClick={() => setShowAccounts(true)}>
                    Подключить первый аккаунт
                  </Button>
                )}
              </div>
            )}
          </main>

          {/* Right Thread Panel */}
          <ThreadPanel
            rootMessage={activeThread}
            chatTitle={selectedChat?.title}
            chatType={selectedChat?.type}
            allMessages={messages}
            currentUsername={auth.user.username}
            draftBody={threadDraftBody}
            onDraftChange={setThreadDraftBody}
            onSendReply={handleThreadSend}
            onClose={() => setActiveThread(null)}
          />
        </div>

        <AccountsModal
          open={showAccounts}
          accounts={accounts}
          onClose={() => setShowAccounts(false)}
          onChanged={() => refreshAccountsAndChats()}
        />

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
