import { useEffect, useRef } from 'react';
import { Loader2, Paperclip, Send, X } from 'lucide-react';
import { Button } from './ui/button.jsx';
import { Input } from './ui/input.jsx';
import { Textarea } from './ui/textarea.jsx';
import { formatFileSize } from './AttachmentList.jsx';

export default function MessageComposer({
  value,
  onChange,
  onSubmit,
  placeholder = 'Написать сообщение...',
  replyingTo,
  replyingToName,
  onCancelReply,
  showSubject = false,
  subject = '',
  onSubjectChange,
  compact = false,
  attachments = [],
  onAttachmentsChange,
  isSending = false,
  sendError = '',
}) {
  const fileInputRef = useRef(null);
  const textareaRef = useRef(null);
  const shouldRefocusRef = useRef(false);
  const prevSendingRef = useRef(isSending);

  useEffect(() => {
    if (prevSendingRef.current && !isSending && shouldRefocusRef.current) {
      shouldRefocusRef.current = false;
      textareaRef.current?.focus();
    }
    prevSendingRef.current = isSending;
  }, [isSending]);

  useEffect(() => {
    if (replyingTo) {
      textareaRef.current?.focus();
    }
  }, [replyingTo]);

  function handleFormSubmit(e) {
    shouldRefocusRef.current = true;
    onSubmit(e);
    requestAnimationFrame(() => {
      textareaRef.current?.focus();
    });
  }

  function handleKeyDown(e) {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      if (value.trim() && !isSending) {
        handleFormSubmit(e);
      }
    }
  }

  function handleFileChange(e) {
    const selected = Array.from(e.target.files || []);
    e.target.value = '';
    if (selected.length > 0 && onAttachmentsChange) {
      onAttachmentsChange([...attachments, ...selected]);
    }
  }

  function handleRemoveAttachment(index) {
    if (!onAttachmentsChange || isSending) return;
    onAttachmentsChange(attachments.filter((_, i) => i !== index));
  }

  return (
    <form onSubmit={handleFormSubmit} className={compact ? 'p-3 pt-2 shrink-0' : 'px-4 pb-3.5 pt-2 shrink-0'}>
      <div className="rounded-2xl border border-border bg-muted/55 backdrop-blur-md shadow-xs focus-within:border-primary/60 focus-within:ring-2 focus-within:ring-primary/20 transition overflow-hidden">
        {replyingTo && (
          <div className="flex items-center justify-between gap-2 border-b border-border bg-muted/50 px-3.5 py-1.5 text-xs">
            <div className="min-w-0 truncate text-muted-foreground">
              <span className="font-semibold text-primary mr-1.5">
                Ответ {replyingToName || 'на сообщение'}:
              </span>
              {replyingTo.body}
            </div>
            <button
              type="button"
              onClick={onCancelReply}
              disabled={isSending}
              className="text-muted-foreground hover:text-foreground cursor-pointer shrink-0 disabled:opacity-50"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        )}

        {showSubject && (
          <div className="border-b border-border px-3.5 py-1.5">
            <Input
              type="text"
              value={subject}
              onChange={(e) => onSubjectChange(e.target.value)}
              placeholder="Тема письма..."
              disabled={isSending}
              className="h-7 border-0 bg-transparent px-0 shadow-none focus-visible:ring-0 text-xs font-medium"
            />
          </div>
        )}

        <div className="flex items-end gap-2 px-2.5 py-2">
          {onAttachmentsChange && (
            <>
              <input
                ref={fileInputRef}
                type="file"
                multiple
                onChange={handleFileChange}
                className="hidden"
              />
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                onClick={() => fileInputRef.current?.click()}
                disabled={isSending}
                title="Прикрепить файл"
                className="h-8 w-8 rounded-full text-muted-foreground hover:text-foreground hover:bg-muted shrink-0"
              >
                <Paperclip className="h-4 w-4" />
              </Button>
            </>
          )}

          <Textarea
            ref={textareaRef}
            rows={1}
            value={value}
            onChange={(e) => onChange(e.target.value)}
            onKeyDown={handleKeyDown}
            placeholder={placeholder}
            readOnly={isSending}
            aria-busy={isSending}
            className="border-0 bg-transparent shadow-none focus-visible:ring-0 px-1 py-1.5 text-sm min-h-[36px] max-h-32 resize-none flex-1"
          />

          <button
            type="submit"
            disabled={!value.trim() || isSending}
            onMouseDown={(e) => e.preventDefault()}
            title="Отправить (Enter)"
            className="h-8 w-8 rounded-full bg-primary hover:bg-primary/90 disabled:opacity-40 text-primary-foreground flex items-center justify-center shrink-0 transition active:scale-95 cursor-pointer shadow-sm shadow-blue-500/30"
          >
            {isSending ? (
              <Loader2 className="h-4 w-4 animate-spin" />
            ) : (
              <Send className="h-3.5 w-3.5" />
            )}
          </button>
        </div>

        {attachments.length > 0 && (
          <div className="flex flex-wrap gap-1.5 px-3.5 pb-2">
            {attachments.map((file, idx) => (
              <div
                key={`${file.name}-${file.size}-${idx}`}
                className="inline-flex items-center gap-1.5 rounded-full border border-border bg-background/60 px-2.5 py-0.5 text-xs text-foreground max-w-full"
              >
                <Paperclip className="h-3 w-3 text-muted-foreground shrink-0" />
                <span className="truncate max-w-[160px] font-medium">{file.name}</span>
                <span className="text-[10px] text-muted-foreground shrink-0">
                  {formatFileSize(file.size)}
                </span>
                <button
                  type="button"
                  onClick={() => handleRemoveAttachment(idx)}
                  disabled={isSending}
                  aria-label={`Удалить ${file.name}`}
                  className="text-muted-foreground hover:text-foreground cursor-pointer shrink-0 disabled:opacity-50"
                >
                  <X className="h-3 w-3" />
                </button>
              </div>
            ))}
          </div>
        )}

        {sendError && (
          <div className="px-3.5 pb-2 text-xs text-destructive">
            {sendError}
          </div>
        )}
      </div>
    </form>
  );
}
