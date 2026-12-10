import { MessageSquare } from 'lucide-react';
import { Button } from './ui/button.jsx';

export default function EmptyChatState({ accountsCount, onOpenAccounts }) {
  return (
    <div className="flex-1 flex flex-col items-center justify-center text-muted-foreground gap-3 px-4">
      <div className="h-14 w-14 rounded-3xl bg-muted/60 border border-border flex items-center justify-center">
        <MessageSquare className="h-7 w-7 text-muted-foreground/70" />
      </div>
      <div className="text-center space-y-1">
        <p className="text-sm font-semibold text-foreground">
          Выберите канал или диалог
        </p>
        <p className="text-xs text-muted-foreground">
          Все сообщения из Telegram, Mattermost и Email в одном окне
        </p>
      </div>
      {accountsCount === 0 && (
        <Button size="sm" className="rounded-full" onClick={onOpenAccounts}>
          Подключить первый аккаунт
        </Button>
      )}
    </div>
  );
}
