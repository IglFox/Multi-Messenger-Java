import { useState } from 'react';
import {
  Plus,
  Search,
  Hash,
  Mail,
  MessageSquare,
  ChevronDown,
  ChevronRight,
} from 'lucide-react';
import { cn } from '../lib/utils.js';
import { Avatar } from './ui/avatar.jsx';
import { Tooltip } from './ui/tooltip.jsx';

const PROVIDERS = [
  { id: null, label: 'Все', short: 'Все' },
  { id: 'TELEGRAM', label: 'Telegram', short: 'TG' },
  { id: 'MATTERMOST', label: 'Mattermost', short: 'MM' },
  { id: 'EMAIL', label: 'Email', short: 'Mail' },
];

const PROVIDER_SHORT = {
  TELEGRAM: 'TG',
  MATTERMOST: 'MM',
  EMAIL: 'Mail',
};

const PROVIDER_DOT = {
  TELEGRAM: 'bg-sky-500',
  MATTERMOST: 'bg-blue-600',
  EMAIL: 'bg-amber-500',
};

function ChatIcon({ chat }) {
  if (chat.type === 'EMAIL_THREAD') {
    return <Mail className="h-3.5 w-3.5 text-sidebar-muted shrink-0" strokeWidth={1.75} />;
  }
  if (chat.type === 'PRIVATE') {
    return <Avatar name={chat.title} size="xs" />;
  }
  return <Hash className="h-3.5 w-3.5 text-sidebar-muted shrink-0" strokeWidth={1.75} />;
}

export default function ChatSidebar({
  chats,
  selectedChatId,
  onSelectChat,
  providerFilter,
  onProviderFilterChange,
  onOpenAccounts,
  accountsCount,
  className,
}) {
  const [localFilter, setLocalFilter] = useState('');
  const [channelsOpen, setChannelsOpen] = useState(true);
  const [dmsOpen, setDmsOpen] = useState(true);

  const filtered = chats.filter((c) => {
    if (!localFilter.trim()) return true;
    return c.title?.toLowerCase().includes(localFilter.trim().toLowerCase());
  });

  const channelChats = filtered.filter((c) => c.type !== 'PRIVATE');
  const dmChats = filtered.filter((c) => c.type === 'PRIVATE');

  return (
    <aside
      className={cn(
        'w-full md:w-68 lg:w-72 shrink-0 bg-sidebar text-sidebar-foreground border-r border-sidebar-border flex flex-col select-none',
        className
      )}
    >
      {/* Workspace Header */}
      <div className="h-12 px-4 flex items-center justify-between border-b border-sidebar-border shrink-0">
        <div className="min-w-0">
          <div className="text-sm font-semibold tracking-tight text-foreground truncate">Чаты</div>
          <div className="text-[11px] text-sidebar-muted tabular-nums">
            {accountsCount} {accountsCount === 1 ? 'аккаунт' : 'аккаунтов'}
          </div>
        </div>
        <Tooltip content="Подключить аккаунт">
          <button
            type="button"
            onClick={onOpenAccounts}
            className="h-7 w-7 rounded-lg border border-border bg-background hover:bg-muted text-foreground flex items-center justify-center transition active:scale-[0.98] cursor-pointer"
          >
            <Plus className="h-4 w-4" strokeWidth={1.75} />
          </button>
        </Tooltip>
      </div>

      {/* Find channel & provider tabs */}
      <div className="p-3 space-y-2.5 border-b border-sidebar-border shrink-0">
        <div className="relative flex items-center">
          <Search className="h-3.5 w-3.5 text-sidebar-muted absolute left-2.5 pointer-events-none" strokeWidth={1.75} />
          <input
            type="text"
            value={localFilter}
            onChange={(e) => setLocalFilter(e.target.value)}
            placeholder="Найти чат..."
            className="w-full h-8 rounded-lg bg-background border border-border pl-8 pr-2.5 text-xs text-foreground placeholder:text-sidebar-muted outline-none focus:border-primary focus:ring-2 focus:ring-primary/15 transition"
          />
        </div>

        <div className="grid grid-cols-4 gap-1 rounded-lg bg-muted p-0.5">
          {PROVIDERS.map((p) => {
            const active = providerFilter === p.id;
            return (
              <button
                key={p.label}
                type="button"
                onClick={() => onProviderFilterChange(p.id)}
                className={cn(
                  'py-1 rounded-md text-[11px] font-medium transition cursor-pointer',
                  active
                    ? 'bg-background text-foreground shadow-2xs'
                    : 'text-sidebar-muted hover:text-foreground'
                )}
              >
                {p.short}
              </button>
            );
          })}
        </div>
      </div>

      {/* Chat lists */}
      <div className="flex-1 overflow-y-auto py-2 px-2 space-y-4">
        {/* Channels & Groups */}
        <div>
          <button
            type="button"
            onClick={() => setChannelsOpen((v) => !v)}
            className="w-full flex items-center justify-between px-2 py-1 text-[11px] font-semibold text-sidebar-muted hover:text-foreground transition cursor-pointer"
          >
            <span className="flex items-center gap-1">
              {channelsOpen ? (
                <ChevronDown className="h-3 w-3" strokeWidth={1.75} />
              ) : (
                <ChevronRight className="h-3 w-3" strokeWidth={1.75} />
              )}
              Каналы и почта
            </span>
            <span className="text-[10px] tabular-nums opacity-75">{channelChats.length}</span>
          </button>

          {channelsOpen && (
            <div className="mt-0.5 space-y-0.5">
              {channelChats.map((chat) => (
                <ChatRow
                  key={chat.id}
                  chat={chat}
                  active={selectedChatId === chat.id}
                  onSelect={() => onSelectChat(chat)}
                />
              ))}
            </div>
          )}
        </div>

        {/* Direct Messages */}
        <div>
          <button
            type="button"
            onClick={() => setDmsOpen((v) => !v)}
            className="w-full flex items-center justify-between px-2 py-1 text-[11px] font-semibold text-sidebar-muted hover:text-foreground transition cursor-pointer"
          >
            <span className="flex items-center gap-1">
              {dmsOpen ? (
                <ChevronDown className="h-3 w-3" strokeWidth={1.75} />
              ) : (
                <ChevronRight className="h-3 w-3" strokeWidth={1.75} />
              )}
              Личные сообщения
            </span>
            <span className="text-[10px] tabular-nums opacity-75">{dmChats.length}</span>
          </button>

          {dmsOpen && (
            <div className="mt-0.5 space-y-0.5">
              {dmChats.map((chat) => (
                <ChatRow
                  key={chat.id}
                  chat={chat}
                  active={selectedChatId === chat.id}
                  onSelect={() => onSelectChat(chat)}
                />
              ))}
            </div>
          )}
        </div>

        {filtered.length === 0 && (
          <div className="px-3 py-6 text-center text-xs text-sidebar-muted">
            <MessageSquare className="h-5 w-5 mx-auto mb-1.5 opacity-40" strokeWidth={1.75} />
            Чаты не найдены
          </div>
        )}
      </div>

      {/* Footer quick action */}
      <div className="p-2.5 border-t border-sidebar-border shrink-0">
        <button
          type="button"
          onClick={onOpenAccounts}
          className="w-full flex items-center justify-center gap-1.5 rounded-lg py-1.5 text-xs font-medium text-sidebar-muted hover:text-foreground hover:bg-muted transition cursor-pointer"
        >
          <Plus className="h-3.5 w-3.5" strokeWidth={1.75} />
          Добавить аккаунт
        </button>
      </div>
    </aside>
  );
}

function ChatRow({ chat, active, onSelect }) {
  return (
    <button
      type="button"
      onClick={onSelect}
      className={cn(
        'w-full flex items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left text-[13px] transition cursor-pointer group',
        active
          ? 'bg-sidebar-accent text-accent-foreground font-medium'
          : 'text-sidebar-foreground hover:bg-muted/80'
      )}
    >
      <div className="flex items-center gap-2 min-w-0">
        {chat.type === 'PRIVATE' || chat.avatarUrl ? (
          <Avatar
            name={chat.title}
            src={chat.avatarUrl}
            status={chat.type === 'PRIVATE' ? chat.presenceStatus : null}
            size="xs"
          />
        ) : (
          <ChatIcon chat={chat} />
        )}
        <span className="truncate">{chat.title}</span>
      </div>
      <span
        className="shrink-0 flex items-center gap-1 text-[10px] text-sidebar-muted"
        title={chat.provider}
      >
        <span className={cn('h-1.5 w-1.5 rounded-full', PROVIDER_DOT[chat.provider] || 'bg-zinc-400')} />
        {PROVIDER_SHORT[chat.provider] || chat.provider}
      </span>
    </button>
  );
}
