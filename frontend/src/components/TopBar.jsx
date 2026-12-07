import {
  Bell,
  ChevronDown,
  LogOut,
  MessageSquare,
  Moon,
  Settings,
  Sun,
} from 'lucide-react';
import { Avatar } from './ui/avatar.jsx';
import { Tooltip } from './ui/tooltip.jsx';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from './ui/dropdown-menu.jsx';

export default function TopBar({
  user,
  wsConnected,
  accountsCount,
  theme,
  onToggleTheme,
  onOpenAccounts,
  onLogout,
}) {
  return (
    <header className="pt-3 px-3 sm:px-4 shrink-0 flex items-center justify-center z-30">
      <div className="glass-pill rounded-full h-12 px-3 sm:px-4 flex items-center gap-3 sm:gap-4 max-w-full">
        {/* Brand */}
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="h-7 w-7 rounded-full bg-gradient-to-br from-sky-400 to-blue-600 text-white flex items-center justify-center shrink-0 shadow-sm shadow-blue-500/30">
            <MessageSquare className="h-3.5 w-3.5" strokeWidth={2.2} />
          </div>
          <span className="text-sm font-semibold tracking-tight text-foreground truncate">
            Multi-Messenger
          </span>
        </div>

        <div className="h-5 w-px bg-border shrink-0 hidden sm:block" />

        {/* User Profile Pill */}
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button
              type="button"
              className="flex items-center gap-2 rounded-full pl-1 pr-2.5 py-1 hover:bg-muted/70 transition cursor-pointer outline-none min-w-0"
            >
              <Avatar
                name={user?.username || 'U'}
                size="sm"
                status={wsConnected ? 'ONLINE' : 'OFFLINE'}
              />
              <div className="hidden sm:flex flex-col items-start text-left min-w-0 leading-tight">
                <span className="text-xs font-semibold text-foreground truncate max-w-[130px]">
                  {user?.username || 'Пользователь'}
                </span>
                <span className="text-[10px] text-muted-foreground truncate max-w-[130px]">
                  @{user?.username || 'user'}
                </span>
              </div>
              <ChevronDown className="h-3.5 w-3.5 text-muted-foreground shrink-0" />
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="glass-pill">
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
              {theme === 'dark' ? 'Светлое стекло' : 'Тёмное стекло'}
            </DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={onLogout} className="text-destructive focus:text-destructive">
              <LogOut className="h-3.5 w-3.5" strokeWidth={1.75} />
              Выйти
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>

        {/* WS / Notification indicator */}
        <Tooltip content={wsConnected ? 'WebSocket: Live' : 'WebSocket: Offline'}>
          <div className="relative h-8 w-8 rounded-full border border-border bg-muted/50 flex items-center justify-center text-muted-foreground shrink-0">
            <Bell className="h-3.5 w-3.5" strokeWidth={1.85} />
            <span
              className={`absolute top-1.5 right-1.5 h-2 w-2 rounded-full ring-2 ring-background ${
                wsConnected ? 'bg-emerald-500' : 'bg-zinc-400'
              }`}
            />
          </div>
        </Tooltip>

        {/* Theme Switch */}
        <Tooltip content={theme === 'dark' ? 'Переключить на светлую тему' : 'Переключить на тёмную тему'}>
          <button
            type="button"
            role="switch"
            aria-checked={theme === 'dark'}
            onClick={onToggleTheme}
            className="relative h-7 w-12 rounded-full border border-border bg-muted/70 p-0.5 transition cursor-pointer shrink-0 flex items-center"
          >
            <span
              className={`h-5.5 w-5.5 rounded-full bg-foreground/90 text-background shadow-sm flex items-center justify-center transition-transform duration-200 ${
                theme === 'dark' ? 'translate-x-5' : 'translate-x-0'
              }`}
            >
              {theme === 'dark' ? (
                <Moon className="h-3 w-3" strokeWidth={2} />
              ) : (
                <Sun className="h-3 w-3" strokeWidth={2} />
              )}
            </span>
          </button>
        </Tooltip>
      </div>
    </header>
  );
}
