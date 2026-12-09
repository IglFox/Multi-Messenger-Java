import { useCallback, useEffect, useRef, useState } from 'react';
import { ArrowLeft, MessageSquare, MessageSquareText, Hash, Mail, UserRound } from 'lucide-react';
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
import { useTheme } from './hooks/useTheme.js';
import { useAuth } from './hooks/useAuth.js';
import { useChats } from './hooks/useChats.js';
import { useStomp } from './hooks/useStomp.js';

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
  const { theme, toggleTheme } = useTheme();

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

  const resetUiRef = useRef(null);
  const { auth, setAuth, logout, sessionEpochRef, syncedTokenRef } = useAuth(() => {
    resetUiRef.current?.();
  });

  const {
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
    stompHandlers,
  } = useChats({
    auth,
    sessionEpochRef,
    syncedTokenRef,
    onUnauthorized: logout,
  });

  const resetAllUi = useCallback(() => {
    resetChatsState();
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
  }, [resetChatsState]);
  resetUiRef.current = resetAllUi;

  const { wsConnected } = useStomp(auth?.token, {
    ...stompHandlers,
    onAuthError: logout,
  });

  // Reset composer and thread UI when switching chats
  useEffect(() => {
    setReplyingTo(null);
    setActiveThread(null);
    setDraftAttachments([]);
    setSendError('');
    setThreadDraftBody('');
    setThreadDraftAttachments([]);
    setThreadSendError('');
    setDraftSubject('');
  }, [selectedChat?.id]);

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
        logout();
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
        logout();
      } else {
        setThreadSendError(err?.message || 'Ошибка отправки ответа');
      }
    } finally {
      setIsThreadSending(false);
    }
  }

  async function handleForward(targetChatId) {
    if (!forwardingMsg) return;
    const ok = await handleForwardMessage(forwardingMsg.id, targetChatId);
    if (ok) {
      setForwardingMsg(null);
    }
  }

  if (!auth) {
    return <AuthView onAuthenticated={setAuth} />;
  }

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
          onToggleTheme={toggleTheme}
          onOpenAccounts={() => setShowAccounts(true)}
          onLogout={logout}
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
            onSelectChat={setSelectedChat}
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
              if (target) setSelectedChat(target);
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
                  onAuthError={logout}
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
            onAuthError={logout}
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
            onAuthError={logout}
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
