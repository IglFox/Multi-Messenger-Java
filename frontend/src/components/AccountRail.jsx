import { Layers, Plus } from 'lucide-react';
import { cn } from '../lib/utils.js';
import { Tooltip } from './ui/tooltip.jsx';
import { ProviderIcon } from './ProviderIcon.jsx';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from './ui/dropdown-menu.jsx';

const PROVIDER_META = {
  TELEGRAM: {
    label: 'Telegram',
    bg: 'bg-sky-500',
    avatarBg: 'from-sky-400 to-blue-600',
  },
  MATTERMOST: {
    label: 'Mattermost',
    bg: 'bg-indigo-500',
    avatarBg: 'from-indigo-400 to-violet-600',
  },
  EMAIL: {
    label: 'Email',
    bg: 'bg-amber-500',
    avatarBg: 'from-amber-400 to-orange-600',
  },
};

function getAccountInitials(identifier = '') {
  const clean = identifier.replace(/^[+@]/, '').trim();
  if (!clean) return 'AC';
  if (/^\d+$/.test(clean)) return clean.slice(-2);
  const parts = clean.split(/[\s._@-]+/).filter(Boolean);
  if (parts.length >= 2) {
    return (parts[0][0] + parts[1][0]).toUpperCase();
  }
  return clean.slice(0, 2).toUpperCase();
}

const SELF_PRESENCE_DOT = {
  ONLINE: 'bg-emerald-500',
  AWAY: 'bg-amber-400',
  DND: 'bg-rose-500',
  OFFLINE: 'bg-slate-400',
};

const SELF_PRESENCE_LABEL = {
  ONLINE: 'В сети',
  AWAY: 'Отошёл',
  DND: 'Не беспокоить',
  OFFLINE: 'Офлайн',
};

export default function AccountRail({
  accounts,
  selectedAccountId,
  onSelectAccount,
  onOpenAccounts,
  onChangePresence,
  className,
}) {
  return (
    <nav
      aria-label="Аккаунты"
      className={cn(
        'w-16 shrink-0 glass-panel rounded-3xl py-3 flex flex-col items-center justify-between gap-3 select-none',
        className
      )}
    >
      {/* Top: All accounts + Account list */}
      <div className="flex flex-col items-center gap-2.5 w-full overflow-y-auto px-1.5 py-1">
        <Tooltip content="Все аккаунты" side="right">
          <button
            type="button"
            onClick={() => onSelectAccount(null)}
            className={cn(
              'h-10 w-10 rounded-2xl flex items-center justify-center transition-colors cursor-pointer shrink-0 border',
              selectedAccountId === null
                ? 'bg-primary text-primary-foreground border-sky-300/40 shadow-md shadow-blue-500/25'
                : 'bg-muted/60 text-muted-foreground border-border hover:text-foreground hover:bg-muted'
            )}
          >
            <Layers className="h-4 w-4" strokeWidth={1.85} />
          </button>
        </Tooltip>

        <div className="w-7 h-px bg-border shrink-0" />

        {accounts.map((acc) => {
          const meta = PROVIDER_META[acc.provider] || PROVIDER_META.TELEGRAM;
          const isActive = selectedAccountId === acc.id;
          const supportsPresence = acc.provider === 'TELEGRAM' || acc.provider === 'MATTERMOST';
          const dotColor = SELF_PRESENCE_DOT[acc.selfPresence] || null;
          const statusText = SELF_PRESENCE_LABEL[acc.selfPresence] || null;
          const modeLabel = acc.presenceMode === 'MANUAL' ? 'Ручной' : 'Авто';
          const tooltipText = supportsPresence && statusText
            ? `${meta.label}: ${acc.accountIdentifier} (${modeLabel} · ${statusText})`
            : `${meta.label}: ${acc.accountIdentifier}`;

          return (
            <div key={acc.id} className="relative shrink-0">
              <Tooltip side="right" content={tooltipText}>
                <button
                  type="button"
                  onClick={() => onSelectAccount(isActive ? null : acc.id)}
                  className={cn(
                    'relative h-10 w-10 rounded-full flex items-center justify-center text-xs font-bold text-white transition-all cursor-pointer shrink-0 bg-gradient-to-br',
                    meta.avatarBg,
                    isActive
                      ? 'ring-2 ring-sky-400 ring-offset-2 ring-offset-transparent shadow-lg shadow-sky-500/25'
                      : 'opacity-85 hover:opacity-100 hover:brightness-110'
                  )}
                >
                  <span>{getAccountInitials(acc.accountIdentifier)}</span>
                  <span
                    className={cn(
                      'absolute -bottom-0.5 -right-0.5 h-4 w-4 rounded-full flex items-center justify-center border border-black/40 text-white shadow-sm',
                      meta.bg
                    )}
                  >
                    <ProviderIcon provider={acc.provider} className="h-2.5 w-2.5" />
                  </span>
                </button>
              </Tooltip>

              {supportsPresence && onChangePresence && (
                <DropdownMenu>
                  <DropdownMenuTrigger asChild>
                    <button
                      type="button"
                      title="Изменить онлайн-статус"
                      onClick={(e) => e.stopPropagation()}
                      className={cn(
                        'absolute -top-0.5 -left-0.5 h-3.5 w-3.5 rounded-full border-2 border-background shadow-sm cursor-pointer transition-transform hover:scale-110',
                        dotColor || 'bg-slate-400'
                      )}
                    />
                  </DropdownMenuTrigger>
                  <DropdownMenuContent side="right" align="start" sideOffset={10}>
                    <DropdownMenuLabel>
                      Статус ({meta.label})
                    </DropdownMenuLabel>
                    <DropdownMenuSeparator />
                    {acc.provider === 'TELEGRAM' ? (
                      <>
                        <DropdownMenuItem onClick={() => onChangePresence(acc.id, 'AUTO', null)}>
                          <span className="h-2 w-2 rounded-full bg-emerald-500" />
                          <span>Авто (по вкладке){acc.presenceMode === 'AUTO' ? ' ✓' : ''}</span>
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={() => onChangePresence(acc.id, 'MANUAL', 'OFFLINE')}>
                          <span className="h-2 w-2 rounded-full bg-slate-400" />
                          <span>Не показывать онлайн{acc.presenceMode === 'MANUAL' ? ' ✓' : ''}</span>
                        </DropdownMenuItem>
                      </>
                    ) : (
                      <>
                        <DropdownMenuItem onClick={() => onChangePresence(acc.id, 'AUTO', null)}>
                          <span className="h-2 w-2 rounded-full bg-emerald-500" />
                          <span>Авто (Онлайн){acc.presenceMode === 'AUTO' ? ' ✓' : ''}</span>
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={() => onChangePresence(acc.id, 'MANUAL', 'AWAY')}>
                          <span className="h-2 w-2 rounded-full bg-amber-400" />
                          <span>Отошёл{acc.presenceMode === 'MANUAL' && acc.selfPresence === 'AWAY' ? ' ✓' : ''}</span>
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={() => onChangePresence(acc.id, 'MANUAL', 'DND')}>
                          <span className="h-2 w-2 rounded-full bg-rose-500" />
                          <span>Не беспокоить{acc.presenceMode === 'MANUAL' && acc.selfPresence === 'DND' ? ' ✓' : ''}</span>
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={() => onChangePresence(acc.id, 'MANUAL', 'OFFLINE')}>
                          <span className="h-2 w-2 rounded-full bg-slate-400" />
                          <span>Офлайн{acc.presenceMode === 'MANUAL' && acc.selfPresence === 'OFFLINE' ? ' ✓' : ''}</span>
                        </DropdownMenuItem>
                      </>
                    )}
                  </DropdownMenuContent>
                </DropdownMenu>
              )}
            </div>
          );
        })}
      </div>

      {/* Bottom: Add account */}
      <Tooltip content="Подключить аккаунт" side="right">
        <button
          type="button"
          onClick={onOpenAccounts}
          className="h-10 w-10 rounded-full border border-border bg-muted/60 hover:bg-muted text-foreground flex items-center justify-center transition-colors cursor-pointer shrink-0"
        >
          <Plus className="h-4 w-4" strokeWidth={2} />
        </button>
      </Tooltip>
    </nav>
  );
}
