import { useRef } from 'react';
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

  function handleKeyDown(e) {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      if (value.trim() && !isSending) {
        onSubmit(e);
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
    <form onSubmit={onSubmit} className={compact ? 'p-3 border-t border-border' : 'px-5 pb-4 pt-2 shrink-0'}>
      <div className="rounded-xl border border-input bg-card shadow-xs focus-within:border-primary focus-within:ring-2 focus-within:ring-primary/20 transition overflow-hidden">
        {replyingTo && (
          <div className="flex items-center justify-between gap-2 border-b border-border bg-muted/60 px-3 py-1.5 text-xs">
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
          <div className="border-b border-border px-3 py-1.5">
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

        <Textarea
          rows={compact ? 2 : 2}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          onKeyDown={handleKeyDown}
          placeholder={placeholder}
          disabled={isSending}
          className="border-0 bg-transparent shadow-none focus-visible:ring-0 px-3.5 py-2.5 text-sm min-h-[44px] max-h-36"
        />

        {attachments.length > 0 && (
          <div className="flex flex-wrap gap-1.5 px-3 pb-2">
            {attachments.map((file, idx) => (
              <div
                key={`${file.name}-${file.size}-${idx}`}
                className="inline-flex items-center gap-1.5 rounded-md border border-border bg-muted/50 px-2 py-1 text-xs text-foreground max-w-full"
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
          <div className="px-3 pb-1.5 text-xs text-destructive">
            {sendError}
          </div>
        )}

        <div className="flex items-center justify-between px-3 py-1.5 bg-muted/30 border-t border-border/60">
          <div className="flex items-center gap-2 min-w-0">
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
                  className="h-7 w-7 text-muted-foreground hover:text-foreground shrink-0"
                >
                  <Paperclip className="h-3.5 w-3.5" />
                </Button>
              </>
            )}
            <span className="text-[11px] text-muted-foreground hidden sm:inline truncate">
              {attachments.length > 0 && !value.trim() ? (
                'Введите текст сообщения для отправки файлов'
              ) : (
                <>
                  <kbd className="rounded border border-border bg-background px-1 py-0.5 text-[10px]">Enter</kbd> отправить •{' '}
                  <kbd className="rounded border border-border bg-background px-1 py-0.5 text-[10px]">Shift+Enter</kbd> перенос
                </>
              )}
            </span>
          </div>
          <Button
            type="submit"
            size="sm"
            disabled={!value.trim() || isSending}
            className="h-7 px-3 gap-1.5 shrink-0"
          >
            {isSending ? (
              <>
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
                <span className="text-xs">Отправка...</span>
              </>
            ) : (
              <>
                <Send className="h-3.5 w-3.5" />
                <span className="text-xs">Отправить</span>
              </>
            )}
          </Button>
        </div>
      </div>
    </form>
  );
}
