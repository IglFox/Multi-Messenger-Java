import { Send, X } from 'lucide-react';
import { Button } from './ui/button.jsx';
import { Input } from './ui/input.jsx';
import { Textarea } from './ui/textarea.jsx';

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
}) {
  function handleKeyDown(e) {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      if (value.trim()) {
        onSubmit(e);
      }
    }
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
              className="text-muted-foreground hover:text-foreground cursor-pointer shrink-0"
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
          className="border-0 bg-transparent shadow-none focus-visible:ring-0 px-3.5 py-2.5 text-sm min-h-[44px] max-h-36"
        />

        <div className="flex items-center justify-between px-3 py-1.5 bg-muted/30 border-t border-border/60">
          <span className="text-[11px] text-muted-foreground hidden sm:inline">
            <kbd className="rounded border border-border bg-background px-1 py-0.5 text-[10px]">Enter</kbd> отправить •{' '}
            <kbd className="rounded border border-border bg-background px-1 py-0.5 text-[10px]">Shift+Enter</kbd> перенос
          </span>
          <span className="sm:hidden" />
          <Button
            type="submit"
            size="sm"
            disabled={!value.trim()}
            className="h-7 px-3 gap-1.5"
          >
            <Send className="h-3.5 w-3.5" />
            <span className="text-xs">Отправить</span>
          </Button>
        </div>
      </div>
    </form>
  );
}
