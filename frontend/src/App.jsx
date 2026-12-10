import { useCallback, useEffect, useRef, useState } from 'react';
import AuthView from './components/AuthView.jsx';
import AccountsModal from './components/AccountsModal.jsx';
import ForwardModal from './components/ForwardModal.jsx';
import TopBar from './components/TopBar.jsx';
import AccountRail from './components/AccountRail.jsx';
import ChatSidebar from './components/ChatSidebar.jsx';
import ChatHeader from './components/ChatHeader.jsx';
import RateLimitBanner from './components/RateLimitBanner.jsx';
import EmptyChatState from './components/EmptyChatState.jsx';
import MessageList from './components/messages/MessageList.jsx';
import MessageComposer from './components/MessageComposer.jsx';
import ThreadPanel from './components/ThreadPanel.jsx';
import { TooltipProvider } from './components/ui/tooltip.jsx';
import { useTheme } from './hooks/useTheme.js';
import { useAuth } from './hooks/useAuth.js';
import { useChats } from './hooks/useChats.js';
import { useComposer } from './hooks/useComposer.js';
import { useStomp } from './hooks/useStomp.js';
import { formatPresenceLabel, resolveSenderName } from './lib/format.js';

export default function App() {
  const { theme, toggleTheme } = useTheme();

  const [showAccounts, setShowAccounts] = useState(false);
  const [forwardingMsg, setForwardingMsg] = useState(null);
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

  const {
    draftBody,
    setDraftBody,
    draftSubject,
    setDraftSubject,
    draftAttachments,
    setDraftAttachments,
    isSending,
    sendError,
    threadDraftBody,
    setThreadDraftBody,
    threadDraftAttachments,
    setThreadDraftAttachments,
    isThreadSending,
    threadSendError,
    replyingTo,
    setReplyingTo,
    handleSend,
    handleThreadSend,
    resetComposer,
  } = useComposer({
    selectedChat,
    activeThread,
    sendMessageWithAttachments,
    onClearError: useCallback(() => setError(''), [setError]),
    onUnauthorized: logout,
  });

  const resetAllUi = useCallback(() => {
    resetChatsState();
    resetComposer();
    setActiveThread(null);
    setInspectorOpen(false);
    setInspectorTab('THREAD');
    setShowAccounts(false);
    setForwardingMsg(null);
  }, [resetChatsState, resetComposer]);
  resetUiRef.current = resetAllUi;

  const { wsConnected } = useStomp(auth?.token, {
    ...stompHandlers,
    onAuthError: logout,
  });

  // Reset active thread when switching chats
  useEffect(() => {
    setActiveThread(null);
  }, [selectedChat?.id]);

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
                <ChatHeader
                  chat={selectedChat}
                  presenceLabel={selectedPresenceLabel}
                  error={error}
                  inspectorOpen={inspectorOpen}
                  inspectorTab={inspectorTab}
                  onBack={() => setSelectedChat(null)}
                  onOpenProfile={() => {
                    setInspectorTab('PROFILE');
                    setInspectorOpen(true);
                  }}
                  onToggleThread={() => {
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
                  onToggleProfile={() => {
                    if (inspectorOpen && inspectorTab === 'PROFILE') {
                      setInspectorOpen(false);
                    } else {
                      setInspectorTab('PROFILE');
                      setInspectorOpen(true);
                    }
                  }}
                />

                <RateLimitBanner
                  provider={selectedChat.provider}
                  rateLimitUntil={activeRateLimitUntil}
                />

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
              <EmptyChatState
                accountsCount={accounts.length}
                onOpenAccounts={() => setShowAccounts(true)}
              />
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
