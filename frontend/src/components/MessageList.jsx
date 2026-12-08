import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Check, CheckCheck, ChevronDown, ChevronUp, Forward, Mail, MessageSquareText, Pencil, Reply, Trash2, X } from 'lucide-react';
import { Avatar } from './ui/avatar.jsx';
import { Badge } from './ui/badge.jsx';
import { Tooltip } from './ui/tooltip.jsx';
import AttachmentList from './AttachmentList.jsx';
import { cn } from '../lib/utils.js';

function formatDayLabel(iso) {
  const d = new Date(iso);
  const now = new Date();
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const msgDay = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  const diffDays = Math.round((today - msgDay) / 86400000);
  if (diffDays === 0) return 'Сегодня';
  if (diffDays === 1) return 'Вчера';
  return d.toLocaleDateString('ru-RU', { day: 'numeric', month: 'long', year: 'numeric' });
}

function sameDay(a, b) {
  const da = new Date(a);
  const db = new Date(b);
  return (
    da.getFullYear() === db.getFullYear() &&
    da.getMonth() === db.getMonth() &&
    da.getDate() === db.getDate()
  );
}

function isFallbackSender(raw) {
  const trimmed = raw?.trim();
  return !trimmed || /^Telegram #-?\d+$/i.test(trimmed) || /^-?\d+$/.test(trimmed);
}

export function pluralizeReplies(count) {
  const mod10 = count % 10;
  const mod100 = count % 100;
  if (mod10 === 1 && mod100 !== 11) return 'ответ';
  if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return 'ответа';
  return 'ответов';
}

export function resolveSenderName(msg, chatTitle, chatType, currentUsername) {
  if (msg.direction === 'OUTGOING') {
    return currentUsername || 'Вы';
  }
  if (!isFallbackSender(msg.senderName)) {
    return msg.senderName.trim();
  }
  if (chatType === 'PRIVATE' && chatTitle) {
    return chatTitle;
  }
  return 'Участник';
}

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
  const loadStateRef = useRef({ hasMore, isLoadingMore, historyFullySynced, rateLimitUntil, autoLoadBlocked, onLoadMore });
  loadStateRef.current = { hasMore, isLoadingMore, historyFullySynced, rateLimitUntil, autoLoadBlocked, onLoadMore };
  const [expandedEmails, setExpandedEmails] = useState({});
  const [emailHeights, setEmailHeights] = useState({});
  const [editingMsgId, setEditingMsgId] = useState(null);
  const [editDraft, setEditDraft] = useState('');
  const [editSubmitting, setEditSubmitting] = useState(false);
  const [deletingMsgId, setDeletingMsgId] = useState(null);
  const [deleteSubmitting, setDeleteSubmitting] = useState(false);

  const toggleEmailExpand = (id) => {
    setExpandedEmails((prev) => ({ ...prev, [id]: !prev[id] }));
  };

  const isHtmlBody = (text) =>
    Boolean(text && /<\s*(?:!doctype|html|head|body|table|div|p|span|a|img|br|style)\b/i.test(text));

  const wrapEmailHtml = (html) => `<!doctype html>
<html>
<head>
<meta charset="utf-8" />
<base target="_blank" />
<style>
  html, body { margin: 0; padding: 0; background: #ffffff; color: #111827; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; font-size: 14px; line-height: 1.5; overflow-x: hidden; }
  img { max-width: 100%; height: auto; }
  table { max-width: 100% !important; }
</style>
</head>
<body>${html}</body>
</html>`;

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
    if (!el || !state.hasMore || !state.onLoadMore || state.isLoadingMore || state.historyFullySynced || state.rateLimitUntil || state.autoLoadBlocked) {
      return;
    }
    if (el.scrollTop <= 150) {
      if (scrollDebounceRef.current) {
        clearTimeout(scrollDebounceRef.current);
      }
      scrollDebounceRef.current = setTimeout(() => {
        scrollDebounceRef.current = null;
        const latest = loadStateRef.current;
        if (latest.hasMore && latest.onLoadMore && !latest.isLoadingMore && !latest.historyFullySynced && !latest.rateLimitUntil && !latest.autoLoadBlocked) {
          latest.onLoadMore();
        }
      }, 300);
    }
  };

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
          const timeStr = new Date(msg.sentAt).toLocaleTimeString([], {
            hour: '2-digit',
            minute: '2-digit',
          });

          const threadReplies = !msg.threadRootExternalId && msg.externalMessageId
            ? replyCountByRoot.get(msg.externalMessageId) || 0
            : 0;
          const isDeleted = Boolean(msg.deletedAt);
          const isEditing = editingMsgId === msg.id;
          const isConfirmingDelete = deletingMsgId === msg.id;
          const canEdit = !isDeleted && isOutgoing && supportsEdit && Boolean(msg.externalMessageId) && Boolean(onEditMessage);
          const canDelete = !isDeleted && supportsDelete && Boolean(onDeleteMessage);
          const isReadByPeer = isOutgoing && !isDeleted && supportsOutgoingReadReceipts
            && isOutgoingMessageRead(msg.externalMessageId, lastReadOutboxExternalId);

          const next = idx < visibleMessages.length - 1 ? visibleMessages[idx + 1] : null;
          const isLastInGroup =
            !next ||
            !sameDay(msg.sentAt, next.sentAt) ||
            !isGroupedWithPrev(msg, next, chatTitle, chatType, currentUsername);

          return (
            <div key={msg.id} className="px-4 sm:px-5">
              {showDateDivider && (
                <div className="flex items-center justify-center my-4">
                  <span className="rounded-full border border-border bg-card/90 px-3.5 py-1 text-[11px] font-medium text-muted-foreground shadow-xs">
                    {formatDayLabel(msg.sentAt)}
                  </span>
                </div>
              )}

              <div
                className={cn(
                  'group relative flex items-end gap-2.5',
                  isOutgoing ? 'justify-end' : 'justify-start',
                  grouped ? 'mt-1.5' : 'mt-3'
                )}
              >
                {/* Incoming Avatar on bottom-left of group */}
                {!isOutgoing && (
                  <div className="w-8 shrink-0 flex justify-center">
                    {isLastInGroup ? (
                      <Avatar
                        name={displayName}
                        src={msg.senderAvatarUrl || (chatType === 'PRIVATE' ? chatAvatarUrl : null)}
                        size="sm"
                      />
                    ) : null}
                  </div>
                )}

                {/* Bubble Container */}
                <div
                  className={cn(
                    'relative max-w-[82%] sm:max-w-[72%] rounded-2xl px-3.5 py-2.5',
                    isOutgoing
                      ? 'bubble-outgoing rounded-br-md shadow-sm'
                      : 'bubble-incoming rounded-bl-md text-foreground',
                    activeThreadId === msg.id && 'ring-2 ring-sky-400/60'
                  )}
                >
                  {/* Hover Action Bar */}
                  {!isDeleted && (
                  <div
                    className={cn(
                      'opacity-0 group-hover:opacity-100 focus-within:opacity-100 pointer-events-none group-hover:pointer-events-auto focus-within:pointer-events-auto transition-opacity absolute top-1/2 -translate-y-1/2 z-10 flex items-center gap-0.5 rounded-full border border-border bg-popover p-0.5 shadow-md',
                      isOutgoing ? 'right-full mr-1.5' : 'left-full ml-1.5'
                    )}
                  >
                    <Tooltip content="Ответить">
                      <button
                        type="button"
                        onClick={() => onReply(msg)}
                        className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
                      >
                        <Reply className="h-3 w-3" />
                      </button>
                    </Tooltip>
                    <Tooltip content="Открыть тред">
                      <button
                        type="button"
                        onClick={() => onOpenThread(msg)}
                        className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
                      >
                        <MessageSquareText className="h-3 w-3" />
                      </button>
                    </Tooltip>
                    <Tooltip content="Переслать в другой чат">
                      <button
                        type="button"
                        onClick={() => onForward(msg)}
                        className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
                      >
                        <Forward className="h-3 w-3" />
                      </button>
                    </Tooltip>
                    {canEdit && (
                      <Tooltip content="Редактировать">
                        <button
                          type="button"
                          onClick={() => {
                            setDeletingMsgId(null);
                            setEditingMsgId(msg.id);
                            setEditDraft(msg.body || '');
                          }}
                          className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
                        >
                          <Pencil className="h-3 w-3" />
                        </button>
                      </Tooltip>
                    )}
                    {canDelete && (
                      <Tooltip content="Удалить">
                        <button
                          type="button"
                          onClick={() => {
                            setEditingMsgId(null);
                            setDeletingMsgId(isConfirmingDelete ? null : msg.id);
                          }}
                          className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-destructive/15 hover:text-destructive cursor-pointer"
                        >
                          <Trash2 className="h-3 w-3" />
                        </button>
                      </Tooltip>
                    )}
                  </div>
                  )}

                  {/* Sender name for incoming group messages */}
                  {!isOutgoing && !grouped && chatType !== 'PRIVATE' && (
                    <div className="text-[11px] font-semibold text-sky-400 mb-1">
                      {displayName}
                    </div>
                  )}

                  {msg.replyPreview && (
                    <div
                      className={cn(
                        'mb-1.5 border-l-2 pl-2.5 py-0.5 text-xs rounded-r line-clamp-1',
                        isOutgoing
                          ? 'border-white/50 bg-white/10 text-white/85'
                          : 'border-primary/60 bg-muted/40 text-muted-foreground'
                      )}
                    >
                      {msg.replyPreview}
                    </div>
                  )}

                  {isDeleted ? (
                    <p className={cn(
                      'text-[13px] italic',
                      isOutgoing ? 'text-white/75' : 'text-muted-foreground'
                    )}>
                      Сообщение удалено
                    </p>
                  ) : isEditing ? (
                    <form
                      onSubmit={async (e) => {
                        e.preventDefault();
                        const trimmed = editDraft.trim();
                        if (!trimmed || editSubmitting) return;
                        setEditSubmitting(true);
                        try {
                          await onEditMessage(msg, trimmed);
                          setEditingMsgId(null);
                        } finally {
                          setEditSubmitting(false);
                        }
                      }}
                      className="space-y-1.5 min-w-[200px]"
                    >
                      <textarea
                        value={editDraft}
                        onChange={(e) => setEditDraft(e.target.value)}
                        onKeyDown={(e) => {
                          if (e.key === 'Escape') {
                            setEditingMsgId(null);
                          }
                        }}
                        rows={2}
                        autoFocus
                        className="w-full rounded-xl bg-background/90 text-foreground border border-border px-2.5 py-1.5 text-[13px] outline-none focus:ring-2 focus:ring-primary/30 resize-y"
                      />
                      <div className="flex items-center justify-end gap-1.5">
                        <button
                          type="button"
                          onClick={() => setEditingMsgId(null)}
                          className="rounded-lg px-2 py-0.5 text-[11px] bg-black/15 hover:bg-black/25 cursor-pointer"
                        >
                          Отмена
                        </button>
                        <button
                          type="submit"
                          disabled={editSubmitting || !editDraft.trim()}
                          className="rounded-lg px-2.5 py-0.5 text-[11px] font-medium bg-primary text-primary-foreground hover:bg-primary/90 disabled:opacity-50 cursor-pointer"
                        >
                          {editSubmitting ? '...' : 'Сохранить'}
                        </button>
                      </div>
                    </form>
                  ) : msg.provider === 'EMAIL' ? (
                    <div className="mt-0.5">
                      {msg.subject && (
                        <div className="flex items-center gap-1.5 pb-2 mb-2 border-b border-border/60 text-[13px] font-semibold">
                          <Mail className="h-3.5 w-3.5 text-amber-400 shrink-0" />
                          <span className="truncate">{msg.subject}</span>
                        </div>
                      )}
                      {(() => {
                        const bodyText = msg.body || '';
                        const expanded = Boolean(expandedEmails[msg.id]);

                        if (isHtmlBody(bodyText)) {
                          const measured = emailHeights[msg.id] || 240;
                          const isTall = measured > 420;
                          const displayHeight = expanded ? measured : Math.min(measured, 420);
                          return (
                            <>
                              <div className="overflow-hidden rounded-xl border border-border/60 bg-white">
                                <iframe
                                  title={msg.subject || `Email ${msg.id}`}
                                  sandbox="allow-same-origin allow-popups allow-popups-to-escape-sandbox"
                                  srcDoc={wrapEmailHtml(bodyText)}
                                  style={{ height: `${displayHeight}px` }}
                                  className="w-full border-0 block"
                                  onLoad={(e) => {
                                    try {
                                      const doc = e.currentTarget.contentDocument;
                                      const h = Math.max(
                                        doc?.body?.scrollHeight || 0,
                                        doc?.documentElement?.scrollHeight || 0
                                      );
                                      if (h > 40) {
                                        setEmailHeights((prev) =>
                                          prev[msg.id] === h ? prev : { ...prev, [msg.id]: h }
                                        );
                                      }
                                    } catch {
                                      // ignore cross-origin access errors
                                    }
                                  }}
                                />
                              </div>
                              {isTall && (
                                <button
                                  type="button"
                                  onClick={() => toggleEmailExpand(msg.id)}
                                  className={cn(
                                    'mt-2 inline-flex items-center gap-1 text-xs font-medium hover:underline cursor-pointer',
                                    isOutgoing ? 'text-white/90' : 'text-primary'
                                  )}
                                >
                                  {expanded ? (
                                    <>
                                      <ChevronUp className="h-3.5 w-3.5" />
                                      Свернуть письмо
                                    </>
                                  ) : (
                                    <>
                                      <ChevronDown className="h-3.5 w-3.5" />
                                      Показать полностью
                                    </>
                                  )}
                                </button>
                              )}
                            </>
                          );
                        }

                        const isLong = bodyText.length > 550 || bodyText.split('\n').length > 10;
                        return (
                          <>
                            <p
                              className={cn(
                                'text-[13.5px] leading-relaxed whitespace-pre-wrap break-words [overflow-wrap:anywhere]',
                                isLong && !expanded && 'line-clamp-8'
                              )}
                            >
                              {bodyText || '(пустое письмо)'}
                            </p>
                            {isLong && (
                              <button
                                type="button"
                                onClick={() => toggleEmailExpand(msg.id)}
                                className={cn(
                                  'mt-2 inline-flex items-center gap-1 text-xs font-medium hover:underline cursor-pointer',
                                  isOutgoing ? 'text-white/90' : 'text-primary'
                                )}
                              >
                                {expanded ? (
                                  <>
                                    <ChevronUp className="h-3.5 w-3.5" />
                                    Свернуть письмо
                                  </>
                                ) : (
                                  <>
                                    <ChevronDown className="h-3.5 w-3.5" />
                                    Показать полностью
                                  </>
                                )}
                              </button>
                            )}
                          </>
                        );
                      })()}
                    </div>
                  ) : (
                    <>
                      {msg.subject && (
                        <div className="mb-1 inline-block rounded-lg bg-amber-500/15 border border-amber-400/25 px-2 py-0.5 text-xs font-semibold text-amber-300">
                          {msg.subject}
                        </div>
                      )}

                      <p className="text-[13.5px] leading-relaxed whitespace-pre-wrap break-words [overflow-wrap:anywhere]">
                        {msg.body}
                      </p>
                    </>
                  )}

                  <AttachmentList attachments={msg.attachments} onAuthError={onAuthError} />

                  {isConfirmingDelete && (
                    <div className="mt-2 pt-1.5 border-t border-border/40 flex flex-wrap items-center justify-end gap-1.5 text-[11px]">
                      <span className={isOutgoing ? 'text-white/80 mr-auto' : 'text-muted-foreground mr-auto'}>
                        Удалить?
                      </span>
                      {supportsRevokeForEveryone && (
                        <button
                          type="button"
                          disabled={deleteSubmitting}
                          onClick={async () => {
                            setDeleteSubmitting(true);
                            try {
                              await onDeleteMessage(msg, true);
                              setDeletingMsgId(null);
                            } finally {
                              setDeleteSubmitting(false);
                            }
                          }}
                          className="rounded-lg px-2 py-0.5 bg-destructive text-destructive-foreground hover:bg-destructive/90 font-medium cursor-pointer disabled:opacity-50"
                        >
                          У всех
                        </button>
                      )}
                      <button
                        type="button"
                        disabled={deleteSubmitting}
                        onClick={async () => {
                          setDeleteSubmitting(true);
                          try {
                            await onDeleteMessage(msg, false);
                            setDeletingMsgId(null);
                          } finally {
                            setDeleteSubmitting(false);
                          }
                        }}
                        className="rounded-lg px-2 py-0.5 bg-black/20 hover:bg-black/30 font-medium cursor-pointer disabled:opacity-50"
                      >
                        {supportsRevokeForEveryone ? 'У себя' : 'Удалить'}
                      </button>
                      <button
                        type="button"
                        onClick={() => setDeletingMsgId(null)}
                        className="rounded-lg p-0.5 hover:bg-black/20 cursor-pointer"
                        title="Отмена"
                      >
                        <X className="h-3 w-3" />
                      </button>
                    </div>
                  )}

                  <div className="mt-1 flex items-center justify-end gap-1.5">
                    {threadReplies > 0 && (
                      <button
                        type="button"
                        onClick={() => onOpenThread(msg)}
                        className={cn(
                          'mr-auto inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-medium transition cursor-pointer',
                          isOutgoing
                            ? 'bg-white/15 text-white hover:bg-white/25'
                            : 'bg-muted/80 text-primary hover:bg-muted'
                        )}
                      >
                        <MessageSquareText className="h-2.5 w-2.5" />
                        <span>
                          {threadReplies} {pluralizeReplies(threadReplies)}
                        </span>
                      </button>
                    )}
                    {msg.editedAt && !isDeleted && (
                      <span
                        className={cn(
                          'text-[10px] italic select-none',
                          isOutgoing ? 'text-white/70' : 'text-muted-foreground'
                        )}
                      >
                        изменено
                      </span>
                    )}
                    <span
                      className={cn(
                        'text-[10px] tabular-nums select-none',
                        isOutgoing ? 'text-white/75' : 'text-muted-foreground'
                      )}
                    >
                      {timeStr}
                    </span>
                    {isOutgoing && !isDeleted && (
                      isReadByPeer ? (
                        <CheckCheck className="h-3.5 w-3.5 text-sky-200 shrink-0" title="Прочитано" />
                      ) : (
                        <Check className="h-3.5 w-3.5 text-white/75 shrink-0" title="Отправлено" />
                      )
                    )}
                  </div>
                </div>
              </div>
            </div>
          );
        })
      )}
      <div ref={endRef} />
    </div>
  );
}
