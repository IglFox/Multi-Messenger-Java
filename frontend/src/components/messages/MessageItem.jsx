import { memo, useEffect, useState } from 'react';
import { Check, CheckCheck, ChevronDown, ChevronUp, Mail, MessageSquareText, X } from 'lucide-react';
import { Avatar } from '../ui/avatar.jsx';
import AttachmentList from '../AttachmentList.jsx';
import DateDivider from './DateDivider.jsx';
import MessageActions from './MessageActions.jsx';
import { cn } from '../../lib/utils.js';
import { formatTime, pluralizeReplies } from '../../lib/format.js';

function isHtmlBody(text) {
  return Boolean(text && /<\s*(?:!doctype|html|head|body|table|div|p|span|a|img|br|style)\b/i.test(text));
}

function wrapEmailHtml(html) {
  return `<!doctype html>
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
}

const MessageItem = memo(function MessageItem({
  msg,
  showDateDivider,
  grouped,
  isLastInGroup,
  displayName,
  chatType,
  chatAvatarUrl,
  threadReplies,
  isActiveThread,
  isEditing,
  isConfirmingDelete,
  canEdit,
  canDelete,
  supportsRevokeForEveryone,
  isReadByPeer,
  onReply,
  onOpenThread,
  onForward,
  onStartEdit,
  onCancelEdit,
  onEditMessage,
  onToggleDelete,
  onCancelDelete,
  onDeleteMessage,
  onAuthError,
}) {
  const [expandedEmail, setExpandedEmail] = useState(false);
  const [emailHeight, setEmailHeight] = useState(240);
  const [editDraft, setEditDraft] = useState(msg.body || '');
  const [editSubmitting, setEditSubmitting] = useState(false);
  const [deleteSubmitting, setDeleteSubmitting] = useState(false);

  useEffect(() => {
    if (isEditing) {
      setEditDraft(msg.body || '');
    }
  }, [isEditing, msg.body]);

  const isOutgoing = msg.direction === 'OUTGOING';
  const isDeleted = Boolean(msg.deletedAt);
  const timeStr = formatTime(msg.sentAt);

  return (
    <div className="px-4 sm:px-5">
      {showDateDivider && <DateDivider date={msg.sentAt} />}

      <div
        className={cn(
          'group relative flex items-end gap-2.5',
          isOutgoing ? 'justify-end' : 'justify-start',
          grouped ? 'mt-1.5' : 'mt-3'
        )}
      >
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

        <div
          className={cn(
            'relative max-w-[82%] sm:max-w-[72%] rounded-2xl px-3.5 py-2.5',
            isOutgoing
              ? 'bubble-outgoing rounded-br-md shadow-sm'
              : 'bubble-incoming rounded-bl-md text-foreground',
            isActiveThread && 'ring-2 ring-sky-400/60'
          )}
        >
          {!isDeleted && (
            <MessageActions
              isOutgoing={isOutgoing}
              canEdit={canEdit}
              canDelete={canDelete}
              onReply={() => onReply(msg)}
              onOpenThread={() => onOpenThread(msg)}
              onForward={() => onForward(msg)}
              onStartEdit={() => onStartEdit(msg.id)}
              onToggleDelete={() => onToggleDelete(msg.id)}
            />
          )}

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
            <p
              className={cn(
                'text-[13px] italic',
                isOutgoing ? 'text-white/75' : 'text-muted-foreground'
              )}
            >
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
                  onCancelEdit();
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
                    onCancelEdit();
                  }
                }}
                rows={2}
                autoFocus
                className="w-full rounded-xl bg-background/90 text-foreground border border-border px-2.5 py-1.5 text-[13px] outline-none focus:ring-2 focus:ring-primary/30 resize-y"
              />
              <div className="flex items-center justify-end gap-1.5">
                <button
                  type="button"
                  onClick={onCancelEdit}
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
                if (isHtmlBody(bodyText)) {
                  const isTall = emailHeight > 420;
                  const displayHeight = expandedEmail ? emailHeight : Math.min(emailHeight, 420);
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
                                setEmailHeight((prev) => (prev === h ? prev : h));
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
                          onClick={() => setExpandedEmail((v) => !v)}
                          className={cn(
                            'mt-2 inline-flex items-center gap-1 text-xs font-medium hover:underline cursor-pointer',
                            isOutgoing ? 'text-white/90' : 'text-primary'
                          )}
                        >
                          {expandedEmail ? (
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
                        isLong && !expandedEmail && 'line-clamp-8'
                      )}
                    >
                      {bodyText || '(пустое письмо)'}
                    </p>
                    {isLong && (
                      <button
                        type="button"
                        onClick={() => setExpandedEmail((v) => !v)}
                        className={cn(
                          'mt-2 inline-flex items-center gap-1 text-xs font-medium hover:underline cursor-pointer',
                          isOutgoing ? 'text-white/90' : 'text-primary'
                        )}
                      >
                        {expandedEmail ? (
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
                      onCancelDelete();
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
                    onCancelDelete();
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
                onClick={onCancelDelete}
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
});

export default MessageItem;
