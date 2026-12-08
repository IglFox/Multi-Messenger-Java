import { useState } from 'react';
import {
  MessageSquare,
  Plus,
  Search,
  X,
} from 'lucide-react';
import { cn } from '../lib/utils.js';
import { Avatar } from './ui/avatar.jsx';
import { Badge, providerBadgeVariant } from './ui/badge.jsx';
import { ProviderIcon } from './ProviderIcon.jsx';

const TABS = [
  { id: 'PRIVATE', label: 'Чаты' },
  { id: 'UNREAD', label: 'Непрочитанные' },
  { id: 'GROUPS', label: 'Группы' },
];

const PROVIDER_BG = {
  TELEGRAM: 'bg-sky-500',
  MATTERMOST: 'bg-indigo-500',
  EMAIL: 'bg-amber-500',
};

const CHAT_TYPE_SUBTITLE = {
  PRIVATE: 'Личный чат',
  GROUP: 'Группа',
  CHANNEL: 'Канал',
  EMAIL_THREAD: 'Email-цепочка',
};

function formatChatTime(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  const now = new Date();
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const msgDay = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  const diffDays = Math.round((today - msgDay) / 86400000);
  if (diffDays === 0) {
    return d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  }
  if (diffDays === 1) return 'Вчера';
  return d.toLocaleDateString('ru-RU', { day: '2-digit', month: '2-digit' });
}

export default function ChatSidebar({
  chats,
  selectedChatId,
  onSelectChat,
  unreadChatIds = new Set(),
  searchQuery = '',
  onSearchQueryChange,
  onSearchSubmit,
  searchResults,
  onSelectSearchResult,
  onClearSearch,
  onOpenAccounts,
  accountsCount,
  className,
}) {
  const [activeTab, setActiveTab] = useState('PRIVATE');
  const [stubNotice, setStubNotice] = useState(false);

  const query = searchQuery.trim().toLowerCase();

  const filtered = chats.filter((c) => {
    if (activeTab === 'PRIVATE' && c.type !== 'PRIVATE') return false;
    if (activeTab === 'UNREAD' && !unreadChatIds.has(c.id) && !(c.unreadCount > 0)) return false;
    if (activeTab === 'GROUPS' && c.type === 'PRIVATE') return false;
    if (query && !c.title?.toLowerCase().includes(query)) return false;
    return true;
  });

  function handleStubClick() {
    setStubNotice(true);
    setTimeout(() => setStubNotice(false), 2600);
  }

  return (
    <aside
      className={cn(
        'w-full md:w-72 lg:w-80 shrink-0 glass-panel rounded-3xl flex flex-col overflow-hidden select-none',
        className
      )}
    >
      {/* Search + Segmented Tabs */}
      <div className="p-3.5 pb-2.5 space-y-3 shrink-0">
        <form onSubmit={onSearchSubmit} className="relative flex items-center">
          <Search
            className="h-3.5 w-3.5 text-muted-foreground absolute left-3.5 pointer-events-none"
            strokeWidth={1.85}
          />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => onSearchQueryChange?.(e.target.value)}
            placeholder="Поиск чатов и сообщений..."
            className="w-full h-9 rounded-full bg-muted/65 border border-border pl-9 pr-8 text-xs text-foreground placeholder:text-muted-foreground outline-none focus:border-primary/70 focus:ring-2 focus:ring-primary/20 transition"
          />
          {(searchQuery || searchResults) && (
            <button
              type="button"
              onClick={onClearSearch}
              className="absolute right-2.5 text-muted-foreground hover:text-foreground cursor-pointer"
              title="Очистить поиск"
            >
              <X className="h-3.5 w-3.5" strokeWidth={1.85} />
            </button>
          )}
        </form>

        <div className="flex items-center gap-1 rounded-full bg-muted/55 border border-border p-1">
          {TABS.map((tab) => {
            const active = activeTab === tab.id;
            const unreadCount = tab.id === 'UNREAD'
              ? chats.filter((c) => unreadChatIds.has(c.id) || (c.unreadCount > 0)).length
              : 0;
            return (
              <button
                key={tab.id}
                type="button"
                onClick={() => setActiveTab(tab.id)}
                className={cn(
                  'py-1 px-2.5 rounded-full text-[11px] font-medium transition cursor-pointer flex items-center justify-center gap-1 whitespace-nowrap',
                  tab.id === 'UNREAD' ? 'shrink-0' : 'flex-1',
                  active
                    ? 'bg-background/85 text-foreground shadow-sm border border-border'
                    : 'text-muted-foreground hover:text-foreground'
                )}
              >
                <span>{tab.label}</span>
                {unreadCount > 0 && (
                  <span className="rounded-full bg-primary px-1.5 py-0 text-[9px] font-semibold text-primary-foreground tabular-nums">
                    {unreadCount}
                  </span>
                )}
              </button>
            );
          })}
        </div>
      </div>

      {/* Global Message Search Results (when Enter pressed) */}
      {searchResults ? (
        <div className="flex-1 overflow-y-auto px-2.5 pb-2 space-y-1.5">
          <div className="flex items-center justify-between px-2 py-1 text-[11px] text-muted-foreground">
            <span>Найдено сообщений: {searchResults.length}</span>
            <button
              type="button"
              onClick={onClearSearch}
              className="text-primary hover:underline cursor-pointer font-medium"
            >
              Назад к чатам
            </button>
          </div>
          {searchResults.length === 0 ? (
            <div className="py-10 text-center text-xs text-muted-foreground">
              По запросу ничего не найдено
            </div>
          ) : (
            searchResults.map((m) => (
              <button
                key={m.id}
                type="button"
                onClick={() => onSelectSearchResult?.(m)}
                className="w-full p-2.5 rounded-2xl text-left bg-muted/40 hover:bg-muted/75 border border-border transition cursor-pointer"
              >
                <div className="flex items-center justify-between gap-2 mb-1">
                  <div className="flex items-center gap-1.5 min-w-0">
                    <Badge variant={providerBadgeVariant(m.provider)}>{m.provider}</Badge>
                    {m.senderName && (
                      <span className="text-xs font-semibold text-foreground truncate">
                        {m.senderName}
                      </span>
                    )}
                  </div>
                  <span className="text-[10px] text-muted-foreground tabular-nums shrink-0">
                    {formatChatTime(m.sentAt)}
                  </span>
                </div>
                <p className="text-xs text-foreground/85 line-clamp-2">{m.body}</p>
              </button>
            ))
          )}
        </div>
      ) : (
        /* Chat List */
        <div className="flex-1 overflow-y-auto px-2.5 py-1 space-y-1">
          {filtered.map((chat) => (
            <ChatCard
              key={chat.id}
              chat={chat}
              active={selectedChatId === chat.id}
              unread={unreadChatIds.has(chat.id)}
              onSelect={() => onSelectChat(chat)}
            />
          ))}

          {filtered.length === 0 && (
            <div className="px-3 py-10 text-center text-xs text-muted-foreground space-y-2">
              <MessageSquare className="h-6 w-6 mx-auto opacity-40" strokeWidth={1.75} />
              <p>
                {accountsCount === 0
                  ? 'Нет подключённых аккаунтов'
                  : 'Чаты не найдены'}
              </p>
              {accountsCount === 0 && (
                <button
                  type="button"
                  onClick={onOpenAccounts}
                  className="text-primary hover:underline font-medium cursor-pointer"
                >
                  Подключить аккаунт
                </button>
              )}
            </div>
          )}
        </div>
      )}

      {/* Bottom rounded blue stub button */}
      <div className="p-3 pt-2 shrink-0 space-y-1.5">
        {stubNotice && (
          <div className="text-[11px] text-center text-muted-foreground bg-muted/70 border border-border rounded-xl px-2.5 py-1">
            Заглушка — назначение кнопки зафиксировано в TODO.md
          </div>
        )}
        <button
          type="button"
          onClick={handleStubClick}
          className="w-full h-10 rounded-full bg-primary hover:bg-primary/90 text-primary-foreground text-xs font-semibold shadow-md shadow-blue-600/25 flex items-center justify-center gap-1.5 transition active:scale-[0.98] cursor-pointer"
        >
          <Plus className="h-4 w-4" strokeWidth={2.2} />
          <span>Новый чат</span>
        </button>
      </div>
    </aside>
  );
}

function ChatCard({ chat, active, unread, onSelect }) {
  const badgeBg = PROVIDER_BG[chat.provider] || 'bg-sky-500';

  return (
    <button
      type="button"
      onClick={onSelect}
      className={cn(
        'w-full flex items-center gap-3 rounded-2xl px-3 py-2.5 text-left transition cursor-pointer border',
        active
          ? 'bg-background/65 dark:bg-white/14 border-border shadow-sm'
          : 'border-transparent hover:bg-muted/55'
      )}
    >
      <div className="relative shrink-0">
        <Avatar
          name={chat.title}
          src={chat.avatarUrl}
          status={chat.type === 'PRIVATE' ? chat.presenceStatus : null}
          size="md"
        />
        <span
          className={cn(
            'absolute -bottom-0.5 -right-0.5 h-4 w-4 rounded-full flex items-center justify-center border border-black/35 text-white shadow-xs',
            badgeBg
          )}
          title={chat.provider}
        >
          <ProviderIcon provider={chat.provider} className="h-2.5 w-2.5" />
        </span>
      </div>

      <div className="flex-1 min-w-0">
        <div className="flex items-center justify-between gap-2">
          <span className="text-[13px] font-semibold text-foreground truncate">
            {chat.title}
          </span>
          <span className="text-[10px] text-muted-foreground tabular-nums shrink-0">
            {formatChatTime(chat.lastMessageAt)}
          </span>
        </div>
        <div className="flex items-center justify-between gap-2 mt-0.5">
          <span className="text-[11px] text-muted-foreground truncate">
            {chat.lastMessagePreview || CHAT_TYPE_SUBTITLE[chat.type] || chat.provider}
          </span>
          {(chat.unreadCount > 0 || unread) && (
            chat.unreadCount > 0 ? (
              <span className="min-w-[18px] h-[18px] px-1.5 rounded-full bg-primary text-primary-foreground text-[10px] font-semibold flex items-center justify-center shrink-0 tabular-nums">
                {chat.unreadCount > 99 ? '99+' : chat.unreadCount}
              </span>
            ) : (
              <span className="h-2 w-2 rounded-full bg-primary shrink-0" />
            )
          )}
        </div>
      </div>
    </button>
  );
}
