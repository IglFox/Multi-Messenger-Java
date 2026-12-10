import { ArrowLeft, Hash, Mail, MessageSquareText, UserRound } from 'lucide-react';
import { Avatar } from './ui/avatar.jsx';
import { Badge, providerBadgeVariant } from './ui/badge.jsx';
import { Button } from './ui/button.jsx';

export default function ChatHeader({
  chat,
  presenceLabel,
  error,
  inspectorOpen,
  inspectorTab,
  onBack,
  onOpenProfile,
  onToggleThread,
  onToggleProfile,
}) {
  return (
    <header className="h-14 border-b border-border px-4 flex items-center justify-between shrink-0 bg-muted/20">
      <div className="flex items-center gap-2.5 min-w-0">
        <Button
          variant="ghost"
          size="icon-sm"
          onClick={onBack}
          className="md:hidden shrink-0 rounded-full"
          title="К списку чатов"
        >
          <ArrowLeft className="h-4 w-4" strokeWidth={1.75} />
        </Button>
        <button
          type="button"
          onClick={onOpenProfile || onToggleProfile}
          className="flex items-center gap-2.5 min-w-0 text-left hover:opacity-90 transition cursor-pointer"
        >
          {chat.type === 'PRIVATE' || chat.avatarUrl ? (
            <Avatar
              name={chat.title}
              src={chat.avatarUrl}
              status={chat.type === 'PRIVATE' ? chat.presenceStatus : null}
              size="sm"
            />
          ) : chat.type === 'EMAIL_THREAD' ? (
            <div className="h-8 w-8 rounded-full bg-amber-500/15 border border-amber-400/25 flex items-center justify-center shrink-0">
              <Mail className="h-4 w-4 text-amber-400" strokeWidth={1.75} />
            </div>
          ) : (
            <div className="h-8 w-8 rounded-full bg-indigo-500/15 border border-indigo-400/25 flex items-center justify-center shrink-0">
              <Hash className="h-4 w-4 text-indigo-400" strokeWidth={1.75} />
            </div>
          )}
          <div className="min-w-0">
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-semibold text-foreground truncate">
                {chat.title}
              </h2>
              <Badge variant={providerBadgeVariant(chat.provider)}>
                {chat.provider}
              </Badge>
            </div>
            {chat.type === 'PRIVATE' && presenceLabel ? (
              <p className="text-[11px] text-emerald-400 tabular-nums">
                {presenceLabel}
              </p>
            ) : (
              <p className="hidden sm:block text-[11px] text-muted-foreground">
                {chat.type}
              </p>
            )}
          </div>
        </button>
      </div>

      <div className="flex items-center gap-1.5">
        {error && <span className="text-xs text-destructive mr-1">{error}</span>}
        <Button
          variant={inspectorOpen && inspectorTab === 'THREAD' ? 'secondary' : 'ghost'}
          size="icon-sm"
          className="rounded-full"
          onClick={onToggleThread}
          title="Панель треда"
        >
          <MessageSquareText className="h-4 w-4" strokeWidth={1.75} />
        </Button>
        <Button
          variant={inspectorOpen && inspectorTab === 'PROFILE' ? 'secondary' : 'ghost'}
          size="icon-sm"
          className="rounded-full"
          onClick={onToggleProfile}
          title="Профиль чата"
        >
          <UserRound className="h-4 w-4" strokeWidth={1.75} />
        </Button>
      </div>
    </header>
  );
}
