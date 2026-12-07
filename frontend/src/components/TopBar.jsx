import {
  Search,
  Settings,
  LogOut,
  Sun,
  Moon,
  MessageSquare,
  X,
} from 'lucide-react';
import { Avatar } from './ui/avatar.jsx';
import { Badge, providerBadgeVariant } from './ui/badge.jsx';
import { Tooltip } from './ui/tooltip.jsx';
import {
  DropdownMenu,
  DropdownMenuTrigger,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
} from './ui/dropdown-menu.jsx';

export default function TopBar({
  user,
  wsConnected,
  accountsCount,
  theme,
  onToggleTheme,
  searchQuery,
  onSearchQueryChange,
  onSearchSubmit,
  searchResults,
  onSelectSearchResult,
  onClearSearch,
  onOpenAccounts,
  onLogout,
}) {
  return (
    <header className="h-12 shrink-0 bg-topbar text-topbar-foreground border-b border-border px-4 flex items-center justify-between gap-4 z-30">
      {/* Brand */}
      <div className="flex items-center gap-2.5 min-w-0">
        <div className="h-7 w-7 rounded-lg bg-primary text-primary-foreground flex items-center justify-center shrink-0">
          <MessageSquare className="h-3.5 w-3.5" strokeWidth={2} />
        </div>
        <span className="text-sm font-semibold tracking-tight truncate">
          Multi-Messenger
        </span>
      </div>

      {/* Global Search */}
      <div className="relative flex-1 max-w-md">
        <form onSubmit={onSearchSubmit} className="relative flex items-center">
          <Search className="h-3.5 w-3.5 text-muted-foreground absolute left-3 pointer-events-none" strokeWidth={1.75} />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => onSearchQueryChange(e.target.value)}
            placeholder="Поиск по сообщениям..."
            className="w-full h-8 rounded-lg bg-muted/70 border border-border pl-8 pr-7 text-xs text-foreground placeholder:text-muted-foreground outline-none focus:bg-background focus:border-primary focus:ring-2 focus:ring-primary/15 transition"
          />
          {(searchQuery || searchResults) && (
            <button
              type="button"
              onClick={onClearSearch}
              className="absolute right-2 text-muted-foreground hover:text-foreground cursor-pointer"
              title="Очистить поиск"
            >
              <X className="h-3.5 w-3.5" strokeWidth={1.75} />
            </button>
          )}
        </form>

        {searchResults && (
          <div className="absolute left-0 right-0 top-10 z-50 rounded-xl border border-border bg-popover text-popover-foreground shadow-xl overflow-hidden">
            <div className="flex items-center justify-between px-3 py-2 bg-muted/60 border-b border-border text-[11px] text-muted-foreground">
              <span>Найдено сообщений: {searchResults.length}</span>
              <button
                type="button"
                onClick={onClearSearch}
                className="text-primary hover:underline cursor-pointer font-medium"
              >
                Закрыть
              </button>
            </div>
            <div className="max-h-80 overflow-y-auto divide-y divide-border">
              {searchResults.length === 0 ? (
                <div className="p-4 text-center text-xs text-muted-foreground">
                  Ничего не найдено
                </div>
              ) : (
                searchResults.map((m) => (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => onSelectSearchResult(m)}
                    className="w-full p-3 text-left hover:bg-muted/60 transition cursor-pointer"
                  >
                    <div className="flex items-center justify-between mb-1">
                      <div className="flex items-center gap-2">
                        <Badge variant={providerBadgeVariant(m.provider)}>{m.provider}</Badge>
                        {m.senderName && (
                          <span className="text-xs font-semibold text-foreground">{m.senderName}</span>
                        )}
                      </div>
                      <span className="text-[10px] text-muted-foreground tabular-nums">
                        {new Date(m.sentAt).toLocaleString([], {
                          day: '2-digit',
                          month: '2-digit',
                          hour: '2-digit',
                          minute: '2-digit',
                        })}
                      </span>
                    </div>
                    <p className="text-xs text-foreground/90 line-clamp-2">{m.body}</p>
                  </button>
                ))
              )}
            </div>
          </div>
        )}
      </div>

      {/* Right actions */}
      <div className="flex items-center gap-1.5 shrink-0">
        <Tooltip content={wsConnected ? 'WebSocket подключён' : 'WebSocket отключён'}>
          <div className="hidden sm:flex items-center gap-1.5 h-7 px-2 rounded-lg border border-border bg-muted/40 text-[11px] font-medium text-muted-foreground">
            <span
              className={`h-1.5 w-1.5 rounded-full ${
                wsConnected ? 'bg-emerald-500' : 'bg-zinc-400'
              }`}
            />
            <span>{wsConnected ? 'Live' : 'Offline'}</span>
          </div>
        </Tooltip>

        <Tooltip content={theme === 'dark' ? 'Светлая тема' : 'Тёмная тема'}>
          <button
            type="button"
            onClick={onToggleTheme}
            className="h-8 w-8 rounded-lg flex items-center justify-center text-muted-foreground hover:text-foreground hover:bg-muted transition cursor-pointer"
          >
            {theme === 'dark' ? (
              <Sun className="h-4 w-4" strokeWidth={1.75} />
            ) : (
              <Moon className="h-4 w-4" strokeWidth={1.75} />
            )}
          </button>
        </Tooltip>

        <Tooltip content="Подключённые аккаунты">
          <button
            type="button"
            onClick={onOpenAccounts}
            className="h-8 px-2.5 rounded-lg flex items-center gap-1.5 text-muted-foreground hover:text-foreground hover:bg-muted transition cursor-pointer text-xs font-medium"
          >
            <Settings className="h-4 w-4" strokeWidth={1.75} />
            {accountsCount > 0 && (
              <span className="rounded-full bg-secondary px-1.5 py-0.5 text-[10px] font-semibold text-secondary-foreground tabular-nums">
                {accountsCount}
              </span>
            )}
          </button>
        </Tooltip>

        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button
              type="button"
              className="ml-1 flex items-center gap-2 rounded-full p-0.5 hover:ring-2 hover:ring-border transition cursor-pointer outline-none"
            >
              <Avatar name={user?.username || 'U'} size="sm" />
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end">
            <DropdownMenuLabel>@{user?.username}</DropdownMenuLabel>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={onOpenAccounts}>
              <Settings className="h-3.5 w-3.5" strokeWidth={1.75} />
              Аккаунты ({accountsCount})
            </DropdownMenuItem>
            <DropdownMenuItem onClick={onToggleTheme}>
              {theme === 'dark' ? (
                <Sun className="h-3.5 w-3.5" strokeWidth={1.75} />
              ) : (
                <Moon className="h-3.5 w-3.5" strokeWidth={1.75} />
              )}
              {theme === 'dark' ? 'Светлая тема' : 'Тёмная тема'}
            </DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={onLogout} className="text-destructive focus:text-destructive">
              <LogOut className="h-3.5 w-3.5" strokeWidth={1.75} />
              Выйти
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </header>
  );
}
