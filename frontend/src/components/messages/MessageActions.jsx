import { Forward, MessageSquareText, Pencil, Reply, Trash2 } from 'lucide-react';
import { Tooltip } from '../ui/tooltip.jsx';
import { cn } from '../../lib/utils.js';

export default function MessageActions({
  isOutgoing,
  canEdit,
  canDelete,
  onReply,
  onOpenThread,
  onForward,
  onStartEdit,
  onToggleDelete,
}) {
  return (
    <div
      className={cn(
        'opacity-0 group-hover:opacity-100 focus-within:opacity-100 pointer-events-none group-hover:pointer-events-auto focus-within:pointer-events-auto transition-opacity absolute top-1/2 -translate-y-1/2 z-10 flex items-center gap-0.5 rounded-full border border-border bg-popover p-0.5 shadow-md',
        isOutgoing ? 'right-full mr-1.5' : 'left-full ml-1.5'
      )}
    >
      <Tooltip content="Ответить">
        <button
          type="button"
          onClick={onReply}
          className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
        >
          <Reply className="h-3 w-3" />
        </button>
      </Tooltip>
      <Tooltip content="Открыть тред">
        <button
          type="button"
          onClick={onOpenThread}
          className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
        >
          <MessageSquareText className="h-3 w-3" />
        </button>
      </Tooltip>
      <Tooltip content="Переслать в другой чат">
        <button
          type="button"
          onClick={onForward}
          className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
        >
          <Forward className="h-3 w-3" />
        </button>
      </Tooltip>
      {canEdit && (
        <Tooltip content="Редактировать">
          <button
            type="button"
            onClick={onStartEdit}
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
            onClick={onToggleDelete}
            className="h-6 w-6 rounded-full flex items-center justify-center text-muted-foreground hover:bg-destructive/15 hover:text-destructive cursor-pointer"
          >
            <Trash2 className="h-3 w-3" />
          </button>
        </Tooltip>
      )}
    </div>
  );
}
