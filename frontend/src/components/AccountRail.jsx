import { Layers, Plus } from 'lucide-react';
import { cn } from '../lib/utils.js';
import { Tooltip } from './ui/tooltip.jsx';
import { ProviderIcon } from './ProviderIcon.jsx';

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

export default function AccountRail({
  accounts,
  selectedAccountId,
  onSelectAccount,
  onOpenAccounts,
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

          return (
            <Tooltip
              key={acc.id}
              side="right"
              content={`${meta.label}: ${acc.accountIdentifier}`}
            >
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
