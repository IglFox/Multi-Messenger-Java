import { useEffect, useRef, useState } from 'react';
import {
  Hash,
  Mail,
  MessageSquareText,
  Paperclip,
  Send,
  User,
  X,
  ZoomIn,
} from 'lucide-react';
import { Avatar } from './ui/avatar.jsx';
import { Badge, providerBadgeVariant } from './ui/badge.jsx';
import { Button } from './ui/button.jsx';
import { Dialog, DialogContent } from './ui/dialog.jsx';
import AttachmentList from './AttachmentList.jsx';
import MessageComposer from './MessageComposer.jsx';
import { resolveSenderName, pluralizeReplies } from './MessageList.jsx';
import { cn } from '../lib/utils.js';

const CHAT_TYPE_LABELS = {
  PRIVATE: 'Личный диалог',
  GROUP: 'Групповой чат',
  CHANNEL: 'Канал',
  EMAIL_THREAD: 'Email-цепочка',
};

export default function ThreadPanel({
  isOpen,
  activeTab = 'THREAD',
  onTabChange,
  rootMessage,
  chat,
  account,
  allMessages,
  currentUsername,
  presenceLabel,
  draftBody,
  onDraftChange,
  draftAttachments,
  onDraftAttachmentsChange,
  isSending,
  sendError,
  onSendReply,
  onAuthError,
  onClose,
}) {
  const repliesEndRef = useRef(null);
  const [avatarZoomOpen, setAvatarZoomOpen] = useState(false);

  const rootExtId = rootMessage
    ? rootMessage.threadRootExternalId || rootMessage.externalMessageId
    : null;

  const replies =
    rootMessage && rootExtId
      ? allMessages.filter(
          (m) =>
            m.id !== rootMessage.id &&
            (m.threadRootExternalId === rootExtId || m.replyToExternalId === rootExtId)
        )
      : [];

  useEffect(() => {
    if (activeTab === 'THREAD') {
      repliesEndRef.current?.scrollIntoView({ behavior: 'smooth' });
    }
  }, [rootMessage?.id, replies.length, activeTab]);

  if (!isOpen || !chat) return null;

  const rootAuthor = rootMessage
    ? resolveSenderName(rootMessage, chat.title, chat.type, currentUsername)
    : '';

  const totalAttachments = allMessages.reduce(
    (sum, m) => sum + (m.attachments?.length || 0),
    0
  );

  return (
    <aside className="flex-1 lg:flex-none lg:w-80 xl:w-88 min-w-0 glass-panel rounded-3xl flex flex-col overflow-hidden">
      {/* Header */}
      <div className="px-4 pt-3.5 pb-2.5 flex items-center justify-between shrink-0">
        <span className="text-sm font-semibold text-foreground">
          {activeTab === 'THREAD' ? 'Тред' : 'Профиль'}
        </span>
        <Button
          variant="ghost"
          size="icon-sm"
          onClick={onClose}
          title="Закрыть панель"
          className="h-7 w-7 rounded-full hover:bg-muted/70"
        >
          <X className="h-4 w-4" />
        </Button>
      </div>

      {/* Segmented Tabs: Тред | Профиль */}
      <div className="px-4 pb-3 shrink-0">
        <div className="grid grid-cols-2 gap-1 rounded-full bg-muted/55 border border-border p-1">
          <button
            type="button"
            onClick={() => onTabChange?.('THREAD')}
            className={cn(
              'py-1 rounded-full text-xs font-medium transition cursor-pointer',
              activeTab === 'THREAD'
                ? 'bg-background/85 text-foreground shadow-sm border border-border'
                : 'text-muted-foreground hover:text-foreground'
            )}
          >
            Тред
          </button>
          <button
            type="button"
            onClick={() => onTabChange?.('PROFILE')}
            className={cn(
              'py-1 rounded-full text-xs font-medium transition cursor-pointer',
              activeTab === 'PROFILE'
                ? 'bg-background/85 text-foreground shadow-sm border border-border'
                : 'text-muted-foreground hover:text-foreground'
            )}
          >
            Профиль
          </button>
        </div>
      </div>

      {/* Body */}
      {activeTab === 'THREAD' ? (
        rootMessage ? (
          <>
            <div className="flex-1 overflow-y-auto px-4 pb-3 space-y-4">
              {/* Root Message */}
              <div className="flex gap-3">
                <Avatar name={rootAuthor} size="md" className="mt-0.5 shrink-0" />
                <div className="flex-1 min-w-0">
                  <div className="flex items-baseline gap-2 mb-0.5">
                    <span className="text-xs font-bold text-foreground truncate">
                      {rootAuthor}
                    </span>
                    <span className="text-[10px] text-muted-foreground tabular-nums">
                      {new Date(rootMessage.sentAt).toLocaleTimeString([], {
                        hour: '2-digit',
                        minute: '2-digit',
                      })}
                    </span>
                  </div>
                  {rootMessage.subject && (
                    <div className="text-xs font-semibold text-amber-400 mb-1">
                      {rootMessage.subject}
                    </div>
                  )}
                  <p className="text-[13px] text-foreground/95 whitespace-pre-wrap break-words">
                    {rootMessage.body}
                  </p>
                  <AttachmentList attachments={rootMessage.attachments} onAuthError={onAuthError} />
                </div>
              </div>

              {/* Replies Divider */}
              <div className="flex items-center gap-2 text-[11px] font-medium text-muted-foreground">
                <span>
                  {replies.length} {pluralizeReplies(replies.length)}
                </span>
                <div className="flex-1 border-t border-border" />
              </div>

              {/* Replies List with subtle vertical thread guide */}
              <div className="relative pl-3 border-l border-border space-y-3">
                {replies.map((reply) => {
                  const author = resolveSenderName(reply, chat.title, chat.type, currentUsername);
                  return (
                    <div key={reply.id} className="flex gap-2.5">
                      <Avatar name={author} size="sm" className="mt-0.5 shrink-0" />
                      <div className="flex-1 min-w-0">
                        <div className="flex items-baseline gap-2 mb-0.5">
                          <span className="text-xs font-semibold text-foreground truncate">
                            {author}
                          </span>
                          <span className="text-[10px] text-muted-foreground tabular-nums">
                            {new Date(reply.sentAt).toLocaleTimeString([], {
                              hour: '2-digit',
                              minute: '2-digit',
                            })}
                          </span>
                        </div>
                        <p className="text-[12.5px] text-foreground/90 whitespace-pre-wrap break-words">
                          {reply.body}
                        </p>
                        <AttachmentList attachments={reply.attachments} onAuthError={onAuthError} />
                      </div>
                    </div>
                  );
                })}
                <div ref={repliesEndRef} />
              </div>
            </div>

            <MessageComposer
              compact
              value={draftBody}
              onChange={onDraftChange}
              onSubmit={onSendReply}
              placeholder="Ответить в тред..."
              attachments={draftAttachments}
              onAttachmentsChange={onDraftAttachmentsChange}
              isSending={isSending}
              sendError={sendError}
            />
          </>
        ) : (
          <div className="flex-1 flex flex-col items-center justify-center text-center px-6 text-muted-foreground gap-2.5">
            <MessageSquareText className="h-8 w-8 opacity-35" />
            <p className="text-xs leading-relaxed">
              Нажмите на кнопку треда у любого сообщения в чате, чтобы открыть обсуждение.
            </p>
          </div>
        )
      ) : (
        /* Profile Tab */
        <div className="flex-1 overflow-y-auto px-4 pb-4 space-y-4">
          <div className="flex flex-col items-center text-center pt-2 pb-4 border-b border-border">
            <button
              type="button"
              onClick={() => setAvatarZoomOpen(true)}
              title="Нажмите, чтобы посмотреть поближе"
              className="group relative rounded-full cursor-zoom-in focus:outline-none focus-visible:ring-2 focus-visible:ring-primary"
            >
              <Avatar
                name={chat.title}
                src={chat.avatarUrl}
                status={chat.type === 'PRIVATE' ? chat.presenceStatus : null}
                size="lg"
                className="transition-transform duration-200 group-hover:scale-105"
              />
              <span className="absolute inset-0 rounded-full bg-black/35 opacity-0 group-hover:opacity-100 transition-opacity flex items-center justify-center text-white">
                <ZoomIn className="h-5 w-5" />
              </span>
            </button>
            <h3 className="mt-3 text-sm font-semibold text-foreground break-words max-w-full">
              {chat.title}
            </h3>
            {presenceLabel ? (
              <p className="text-xs text-emerald-400 mt-0.5">{presenceLabel}</p>
            ) : (
              <p className="text-xs text-muted-foreground mt-0.5">
                {CHAT_TYPE_LABELS[chat.type] || chat.type}
              </p>
            )}
            <div className="mt-2.5">
              <Badge variant={providerBadgeVariant(chat.provider)}>{chat.provider}</Badge>
            </div>
          </div>

          <div className="space-y-2.5 text-xs">
            <div className="rounded-2xl bg-muted/45 border border-border p-3 space-y-2">
              <div className="flex items-center justify-between gap-2">
                <span className="text-muted-foreground flex items-center gap-1.5">
                  <User className="h-3.5 w-3.5" />
                  Тип чата
                </span>
                <span className="font-medium text-foreground">
                  {CHAT_TYPE_LABELS[chat.type] || chat.type}
                </span>
              </div>

              {account && (
                <div className="flex items-center justify-between gap-2">
                  <span className="text-muted-foreground flex items-center gap-1.5">
                    {chat.provider === 'TELEGRAM' ? (
                      <Send className="h-3.5 w-3.5" />
                    ) : chat.provider === 'EMAIL' ? (
                      <Mail className="h-3.5 w-3.5" />
                    ) : (
                      <Hash className="h-3.5 w-3.5" />
                    )}
                    Аккаунт
                  </span>
                  <span className="font-medium text-foreground truncate max-w-[150px]">
                    {account.accountIdentifier}
                  </span>
                </div>
              )}

              <div className="flex items-center justify-between gap-2">
                <span className="text-muted-foreground flex items-center gap-1.5">
                  <MessageSquareText className="h-3.5 w-3.5" />
                  Загружено сообщений
                </span>
                <span className="font-medium text-foreground tabular-nums">
                  {allMessages.length}
                </span>
              </div>

              <div className="flex items-center justify-between gap-2">
                <span className="text-muted-foreground flex items-center gap-1.5">
                  <Paperclip className="h-3.5 w-3.5" />
                  Вложений
                </span>
                <span className="font-medium text-foreground tabular-nums">
                  {totalAttachments}
                </span>
              </div>
            </div>
          </div>
        </div>
      )}

      <Dialog open={avatarZoomOpen} onOpenChange={setAvatarZoomOpen}>
        <DialogContent className="max-w-xs p-6 flex flex-col items-center text-center gap-3">
          <Avatar
            name={chat.title}
            src={chat.avatarUrl}
            status={chat.type === 'PRIVATE' ? chat.presenceStatus : null}
            size="lg"
            className="h-44 w-44 text-5xl shadow-xl"
          />
          <div>
            <h4 className="text-base font-semibold text-foreground">{chat.title}</h4>
            {presenceLabel ? (
              <p className="text-xs text-emerald-400 mt-0.5">{presenceLabel}</p>
            ) : (
              <p className="text-xs text-muted-foreground mt-0.5">
                {CHAT_TYPE_LABELS[chat.type] || chat.type}
              </p>
            )}
          </div>
          <Badge variant={providerBadgeVariant(chat.provider)}>{chat.provider}</Badge>
        </DialogContent>
      </Dialog>
    </aside>
  );
}
