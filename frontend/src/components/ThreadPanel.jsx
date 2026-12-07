import { useEffect, useRef } from 'react';
import { X, MessageSquareText } from 'lucide-react';
import { Avatar } from './ui/avatar.jsx';
import { Button } from './ui/button.jsx';
import AttachmentList from './AttachmentList.jsx';
import MessageComposer from './MessageComposer.jsx';
import { resolveSenderName, pluralizeReplies } from './MessageList.jsx';

export default function ThreadPanel({
  rootMessage,
  chatTitle,
  chatType,
  allMessages,
  currentUsername,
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
    repliesEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [rootMessage?.id, replies.length]);

  if (!rootMessage) return null;

  const rootAuthor = resolveSenderName(rootMessage, chatTitle, chatType, currentUsername);

  return (
    <aside className="w-full lg:w-96 shrink-0 border-l border-border bg-background flex flex-col">
      {/* Thread Header */}
      <div className="h-12 px-4 border-b border-border flex items-center justify-between shrink-0">
        <div className="flex items-center gap-2 min-w-0">
          <MessageSquareText className="h-4 w-4 text-primary shrink-0" />
          <span className="text-sm font-bold text-foreground">Thread</span>
          <span className="text-xs text-muted-foreground truncate">{chatTitle}</span>
        </div>
        <Button variant="ghost" size="icon-sm" onClick={onClose} title="Закрыть тред">
          <X className="h-4 w-4" />
        </Button>
      </div>

      {/* Thread Content */}
      <div className="flex-1 overflow-y-auto p-4 space-y-4">
        {/* Root Message */}
        <div className="flex gap-3">
          <Avatar name={rootAuthor} size="md" className="mt-0.5" />
          <div className="flex-1 min-w-0">
            <div className="flex items-baseline gap-2 mb-0.5">
              <span className="text-sm font-bold text-foreground">{rootAuthor}</span>
              <span className="text-[11px] text-muted-foreground">
                {new Date(rootMessage.sentAt).toLocaleTimeString([], {
                  hour: '2-digit',
                  minute: '2-digit',
                })}
              </span>
            </div>
            {rootMessage.subject && (
              <div className="text-xs font-semibold text-amber-600 dark:text-amber-300 mb-1">
                {rootMessage.subject}
              </div>
            )}
            <p className="text-sm text-foreground/95 whitespace-pre-wrap break-words">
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

        {/* Replies List */}
        <div className="space-y-3">
          {replies.map((reply) => {
            const author = resolveSenderName(reply, chatTitle, chatType, currentUsername);
            return (
              <div key={reply.id} className="flex gap-3">
                <Avatar name={author} size="sm" className="mt-0.5" />
                <div className="flex-1 min-w-0">
                  <div className="flex items-baseline gap-2 mb-0.5">
                    <span className="text-xs font-bold text-foreground">{author}</span>
                    <span className="text-[10px] text-muted-foreground">
                      {new Date(reply.sentAt).toLocaleTimeString([], {
                        hour: '2-digit',
                        minute: '2-digit',
                      })}
                    </span>
                  </div>
                  <p className="text-[13px] text-foreground/90 whitespace-pre-wrap break-words">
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

      {/* Thread Reply Composer */}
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
    </aside>
  );
}
