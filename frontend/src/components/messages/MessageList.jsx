import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { MessageSquareText } from 'lucide-react';
import MessageItem from './MessageItem.jsx';
import { isFallbackSender, resolveSenderName, sameDay } from '../../lib/format.js';

function isGroupedWithPrev(prev, curr, chatTitle, chatType, currentUsername) {
  if (!prev) return false;
  if (!sameDay(prev.sentAt, curr.sentAt)) return false;
  if (prev.direction !== curr.direction) return false;
  // In group/email chats, never merge incoming messages from unknown/fallback senders
  if (curr.direction === 'INCOMING' && chatType !== 'PRIVATE') {
    if (isFallbackSender(prev.senderName) || isFallbackSender(curr.senderName)) {
      return false;
    }
  }
  const prevName = resolveSenderName(prev, chatTitle, chatType, currentUsername);
  const currName = resolveSenderName(curr, chatTitle, chatType, currentUsername);
  if (prevName !== currName) return false;
  const diffMs = new Date(curr.sentAt) - new Date(prev.sentAt);
  return diffMs >= 0 && diffMs < 5 * 60 * 1000;
}

function isOutgoingMessageRead(externalMessageId, lastReadOutboxExternalId) {
  if (!externalMessageId || !lastReadOutboxExternalId) return false;
  try {
    return BigInt(externalMessageId) <= BigInt(lastReadOutboxExternalId);
  } catch {
    return false;
  }
}

export default function MessageList({
  chatId,
  messages,
  hasMore = false,
  isLoadingMore = false,
  historyFullySynced = false,
  rateLimitUntil = null,
  autoLoadBlocked = false,
  onLoadMore,
  chatTitle,
  chatType,
  chatAvatarUrl = null,
  currentUsername,
  onReply,
  onOpenThread,
  onForward,
  onEditMessage,
  onDeleteMessage,
  supportsEdit = false,
  supportsDelete = false,
  supportsRevokeForEveryone = false,
  supportsOutgoingReadReceipts = false,
  lastReadOutboxExternalId = null,
  onAuthError,
  activeThreadId,
}) {
  const containerRef = useRef(null);
  const endRef = useRef(null);
  const scrollDebounceRef = useRef(null);
  const suppressScrollRef = useRef(false);
  const prevScrollRef = useRef({ height: 0, firstId: null, lastId: null, chatId: null });
  const loadStateRef = useRef({
    hasMore,
    isLoadingMore,
    historyFullySynced,
    rateLimitUntil,
    autoLoadBlocked,
    onLoadMore,
  });
  loadStateRef.current = {
    hasMore,
    isLoadingMore,
    historyFullySynced,
    rateLimitUntil,
    autoLoadBlocked,
    onLoadMore,
  };

  const [editingMsgId, setEditingMsgId] = useState(null);
  const [deletingMsgId, setDeletingMsgId] = useState(null);

  useLayoutEffect(() => {
    const el = containerRef.current;
    if (!el) return;
    const firstId = messages[0]?.id ?? null;
    const lastId = messages[messages.length - 1]?.id ?? null;
    const prev = prevScrollRef.current;

    if (prev.chatId === chatId && prev.firstId && firstId && prev.firstId !== firstId && el.scrollHeight > prev.height) {
      suppressScrollRef.current = true;
      el.scrollTop += el.scrollHeight - prev.height;
      requestAnimationFrame(() => {
        suppressScrollRef.current = false;
      });
    } else if (prev.chatId !== chatId || (prev.lastId !== lastId && prev.firstId === firstId)) {
      endRef.current?.scrollIntoView({ behavior: prev.chatId === chatId ? 'smooth' : 'auto' });
    }

    prevScrollRef.current = { height: el.scrollHeight, firstId, lastId, chatId };
  }, [chatId, messages]);

  useEffect(() => {
    return () => {
      if (scrollDebounceRef.current) {
        clearTimeout(scrollDebounceRef.current);
      }
    };
  }, [chatId]);

  const handleScroll = () => {
    if (suppressScrollRef.current) return;
    const el = containerRef.current;
    const state = loadStateRef.current;
    if (
      !el ||
      !state.hasMore ||
      !state.onLoadMore ||
      state.isLoadingMore ||
      state.historyFullySynced ||
      state.rateLimitUntil ||
      state.autoLoadBlocked
    ) {
      return;
    }
    if (el.scrollTop <= 150) {
      if (scrollDebounceRef.current) {
        clearTimeout(scrollDebounceRef.current);
      }
      scrollDebounceRef.current = setTimeout(() => {
        scrollDebounceRef.current = null;
        const latest = loadStateRef.current;
        if (
          latest.hasMore &&
          latest.onLoadMore &&
          !latest.isLoadingMore &&
          !latest.historyFullySynced &&
          !latest.rateLimitUntil &&
          !latest.autoLoadBlocked
        ) {
          latest.onLoadMore();
        }
      }, 300);
    }
  };

  const handleStartEdit = useCallback((id) => {
    setDeletingMsgId(null);
    setEditingMsgId(id);
  }, []);

  const handleCancelEdit = useCallback(() => {
    setEditingMsgId(null);
  }, []);

  const handleToggleDelete = useCallback((id) => {
    setEditingMsgId(null);
    setDeletingMsgId((prev) => (prev === id ? null : id));
  }, []);

  const handleCancelDelete = useCallback(() => {
    setDeletingMsgId(null);
  }, []);

  // Group thread replies by threadRootExternalId and hide them from the main channel feed
  const rootExtIds = new Set();
  for (const m of messages) {
    if (!m.threadRootExternalId && m.externalMessageId) {
      rootExtIds.add(m.externalMessageId);
    }
  }

  const replyCountByRoot = new Map();
  for (const m of messages) {
    if (m.threadRootExternalId) {
      replyCountByRoot.set(
        m.threadRootExternalId,
        (replyCountByRoot.get(m.threadRootExternalId) || 0) + 1
      );
    }
  }

  const visibleMessages = messages.filter((m) => {
    if (m.threadRootExternalId && rootExtIds.has(m.threadRootExternalId)) {
      return false;
    }
    if (m.deletedAt) {
      const hasReplies = m.externalMessageId && (replyCountByRoot.get(m.externalMessageId) || 0) > 0;
      if (!hasReplies && activeThreadId !== m.id) {
        return false;
      }
    }
    return true;
  });

  return (
    <div ref={containerRef} onScroll={handleScroll} className="message-scroll-container flex-1 overflow-y-auto py-4">
      {hasMore && onLoadMore && !rateLimitUntil && (
        <div className="flex justify-center pb-3">
          <button
            type="button"
            disabled={isLoadingMore}
            onClick={onLoadMore}
            className="rounded-full border border-border bg-card px-3 py-1 text-xs font-medium text-muted-foreground hover:bg-muted hover:text-foreground transition-colors disabled:opacity-50"
          >
            {isLoadingMore ? 'Загрузка...' : 'Загрузить более ранние сообщения'}
          </button>
        </div>
      )}
      {visibleMessages.length === 0 ? (
        <div className="h-full flex flex-col items-center justify-center text-muted-foreground gap-2 px-4">
          <MessageSquareText className="h-8 w-8 opacity-30" />
          <p className="text-sm">В этом чате пока нет сообщений</p>
        </div>
      ) : (
        visibleMessages.map((msg, idx) => {
          const prev = idx > 0 ? visibleMessages[idx - 1] : null;
          const showDateDivider = !prev || !sameDay(prev.sentAt, msg.sentAt);
          const grouped =
            !showDateDivider &&
            isGroupedWithPrev(prev, msg, chatTitle, chatType, currentUsername);
          const isOutgoing = msg.direction === 'OUTGOING';
          const displayName = resolveSenderName(msg, chatTitle, chatType, currentUsername);
          const threadReplies =
            !msg.threadRootExternalId && msg.externalMessageId
              ? replyCountByRoot.get(msg.externalMessageId) || 0
              : 0;
          const isDeleted = Boolean(msg.deletedAt);
          const canEdit = !isDeleted && isOutgoing && supportsEdit && Boolean(msg.externalMessageId) && Boolean(onEditMessage);
          const canDelete = !isDeleted && supportsDelete && Boolean(onDeleteMessage);
          const isReadByPeer =
            isOutgoing &&
            !isDeleted &&
            supportsOutgoingReadReceipts &&
            isOutgoingMessageRead(msg.externalMessageId, lastReadOutboxExternalId);

          const next = idx < visibleMessages.length - 1 ? visibleMessages[idx + 1] : null;
          const isLastInGroup =
            !next ||
            !sameDay(msg.sentAt, next.sentAt) ||
            !isGroupedWithPrev(msg, next, chatTitle, chatType, currentUsername);

          return (
            <MessageItem
              key={msg.id}
              msg={msg}
              showDateDivider={showDateDivider}
              grouped={grouped}
              isLastInGroup={isLastInGroup}
              displayName={displayName}
              chatType={chatType}
              chatAvatarUrl={chatAvatarUrl}
              threadReplies={threadReplies}
              isActiveThread={activeThreadId === msg.id}
              isEditing={editingMsgId === msg.id}
              isConfirmingDelete={deletingMsgId === msg.id}
              canEdit={canEdit}
              canDelete={canDelete}
              supportsRevokeForEveryone={supportsRevokeForEveryone}
              isReadByPeer={isReadByPeer}
              onReply={onReply}
              onOpenThread={onOpenThread}
              onForward={onForward}
              onStartEdit={handleStartEdit}
              onCancelEdit={handleCancelEdit}
              onEditMessage={onEditMessage}
              onToggleDelete={handleToggleDelete}
              onCancelDelete={handleCancelDelete}
              onDeleteMessage={onDeleteMessage}
              onAuthError={onAuthError}
            />
          );
        })
      )}
      <div ref={endRef} />
    </div>
  );
}
