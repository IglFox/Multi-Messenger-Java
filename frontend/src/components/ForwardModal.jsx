import { useState } from 'react';
import { Search } from 'lucide-react';
import { Dialog, DialogContent } from './ui/dialog.jsx';
import { Input } from './ui/input.jsx';
import { Badge, providerBadgeVariant } from './ui/badge.jsx';

export default function ForwardModal({ message, chats, onClose, onForward }) {
  const [filter, setFilter] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const filteredChats = chats.filter((c) => {
    if (!filter.trim()) return true;
    return c.title?.toLowerCase().includes(filter.trim().toLowerCase());
  });

  async function handleSelect(chatId) {
    setError('');
    setBusy(true);
    try {
      await onForward(chatId);
      setFilter('');
    } catch (err) {
      setError(err?.message || 'Не удалось переслать сообщение');
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog
      open={Boolean(message)}
      onOpenChange={(open) => {
        if (!open) {
          setError('');
          setFilter('');
          onClose();
        }
      }}
    >
      <DialogContent
        className="max-w-md"
        title="Переслать сообщение"
        description="Выберите целевой чат в любом мессенджере"
      >
        {message && (
          <>
            <div className="px-5 py-3 border-b border-border bg-muted/50 text-xs text-muted-foreground line-clamp-2">
              {message.body}
            </div>

            <div className="p-3 border-b border-border space-y-2">
              <div className="relative flex items-center">
                <Search className="h-3.5 w-3.5 text-muted-foreground absolute left-2.5 pointer-events-none" />
                <Input
                  type="text"
                  value={filter}
                  onChange={(e) => setFilter(e.target.value)}
                  placeholder="Поиск чата..."
                  className="h-8 pl-8 text-xs"
                />
              </div>
              {error && (
                <div className="rounded-lg border border-destructive/30 bg-destructive/10 px-3 py-1.5 text-xs text-destructive">
                  {error}
                </div>
              )}
            </div>

            <div className="max-h-72 overflow-y-auto divide-y divide-border">
              {filteredChats.length === 0 ? (
                <div className="p-4 text-center text-xs text-muted-foreground">
                  Чаты не найдены
                </div>
              ) : (
                filteredChats.map((c) => (
                  <button
                    key={c.id}
                    type="button"
                    disabled={busy}
                    onClick={() => handleSelect(c.id)}
                    className="w-full flex items-center justify-between px-4 py-2.5 text-left hover:bg-muted/60 disabled:opacity-50 transition cursor-pointer"
                  >
                    <span className="text-sm font-medium text-foreground truncate">{c.title}</span>
                    <Badge variant={providerBadgeVariant(c.provider)} className="ml-2 shrink-0">
                      {c.provider}
                    </Badge>
                  </button>
                ))
              )}
            </div>
          </>
        )}
      </DialogContent>
    </Dialog>
  );
}
