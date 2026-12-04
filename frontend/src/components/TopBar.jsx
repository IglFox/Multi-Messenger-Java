import {
  Search,
  Settings,
  LogOut,
  Wifi,
  WifiOff,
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
    <header className="h-11 shrink-0 bg-topbar text-topbar-foreground border-b border-white/10 px-3 flex items-center justify-between gap-4 z-30">
      {/* Brand */}
      <div className="flex items-center gap-2.5 min-w-0">
        <div className="h-7 w-7 rounded-lg bg-white/12 flex items-center justify-center text-sky-300 shrink-0">
          <MessageSquare className="h-4 w-4" />
        </div>
        <span className="text-sm font-semibold tracking-tight text-white truncate">
          Multi-Messenger
        </span>
        <span className="hidden sm:inline-flex items-center rounded border border-white/15 bg-white/10 px-1.5 py-0.5 text-[9px] font-bold tracking-wider text-white/80 uppercase">
          Unified
        </span>
      </div>

      {/* Global Search */}
      <div className="relative flex-1 max-w-md">
        <form onSubmit={onSearchSubmit} className="relative flex items-center">
          <Search className="h-3.5 w-3.5 text-white/50 absolute left-3 pointer-events-none" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => onSearchQueryChange(e.target.value)}
            placeholder="Поиск по сообщениям..."
            className="w-full h-7 rounded-md bg-white/10 border border-white/15 pl-8 pr-7 text-xs text-white placeholder:text-white/50 outline-none focus:bg-white/15 focus:border-sky-400/60 transition"
          />
          {(searchQuery || searchResults) && (
            <button
              type="button"
              onClick={onClearSearch}
              className="absolute right-2 text-white/50 hover:text-white cursor-pointer"
              title="Очистить поиск"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          )}
        </form>

        {searchResults && (
          <div className="absolute left-0 right-0 top-9 z-50 rounded-xl border border-border bg-popover text-popover-foreground shadow-2xl overflow-hidden">
            <div className="flex items-center justify-between px-3 py-2 bg-muted/70 border-b border-border text-[11px] text-muted-foreground">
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
                      <span className="text-[10px] text-muted-foreground">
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
          <div
            className={`h-7 w-7 rounded-md flex items-center justify-center ${
              wsConnected ? 'text-emerald-400' : 'text-white/40'
            }`}
          >
            {wsConnected ? <Wifi className="h-3.5 w-3.5" /> : <WifiOff className="h-3.5 w-3.5" />}
          </div>
        </Tooltip>

        <Tooltip content={theme === 'dark' ? 'Светлая тема' : 'Тёмная тема'}>
          <button
            type="button"
            onClick={onToggleTheme}
            className="h-7 w-7 rounded-md flex items-center justify-center text-white/75 hover:text-white hover:bg-white/10 transition cursor-pointer"
          >
            {theme === 'dark' ? <Sun className="h-3.5 w-3.5" /> : <Moon className="h-3.5 w-3.5" />}
          </button>
        </Tooltip>

        <Tooltip content="Подключённые аккаунты">
          <button
            type="button"
            onClick={onOpenAccounts}
            className="relative h-7 px-2 rounded-md flex items-center gap-1.5 text-white/80 hover:text-white hover:bg-white/10 transition cursor-pointer text-xs"
          >
            <Settings className="h-3.5 w-3.5" />
            {accountsCount > 0 && (
              <span className="rounded-full bg-white/15 px-1.5 py-0 text-[10px] font-semibold">
                {accountsCount}
              </span>
            )}
          </button>
        </Tooltip>

        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button
              type="button"
              className="ml-1 flex items-center gap-2 rounded-full p-0.5 hover:ring-2 hover:ring-white/30 transition cursor-pointer outline-none"
            >
              <Avatar name={user?.username || 'U'} size="sm" />
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end">
            <DropdownMenuLabel>@{user?.username}</DropdownMenuLabel>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={onOpenAccounts}>
              <Settings className="h-3.5 w-3.5" />
              Аккаунты ({accountsCount})
            </DropdownMenuItem>
            <DropdownMenuItem onClick={onToggleTheme}>
              {theme === 'dark' ? <Sun className="h-3.5 w-3.5" /> : <Moon className="h-3.5 w-3.5" />}
              {theme === 'dark' ? 'Светлая тема' : 'Тёмная тема'}
            </DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={onLogout} className="text-destructive focus:text-destructive">
              <LogOut className="h-3.5 w-3.5" />
              Выйти
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </header>
  );
}
