import { useState } from 'react';
import { RefreshCw, Trash2, Send, Server, Mail } from 'lucide-react';
import { api } from '../api.js';
import { Dialog, DialogContent } from './ui/dialog.jsx';
import { Button } from './ui/button.jsx';
import { Input } from './ui/input.jsx';
import { Badge, providerBadgeVariant } from './ui/badge.jsx';
import { Tabs, TabsList, TabsTrigger } from './ui/tabs.jsx';
import { Separator } from './ui/separator.jsx';

export default function AccountsModal({ open, accounts, onClose, onChanged, onAuthError }) {
  const [tab, setTab] = useState('TELEGRAM');
  const [error, setError] = useState('');
  const [info, setInfo] = useState('');
  const [busy, setBusy] = useState(false);

  // Telegram
  const [phone, setPhone] = useState('');
  const [tgCodeMap, setTgCodeMap] = useState({});
  const [tgPassMap, setTgPassMap] = useState({});

  // Mattermost
  const [mmUrl, setMmUrl] = useState('http://localhost:8065');
  const [mmToken, setMmToken] = useState('');

  // Email
  const [email, setEmail] = useState('');
  const [imapHost, setImapHost] = useState('imap.yandex.ru');
  const [imapPort, setImapPort] = useState(993);
  const [smtpHost, setSmtpHost] = useState('smtp.yandex.ru');
  const [smtpPort, setSmtpPort] = useState(465);
  const [appPassword, setAppPassword] = useState('');

  async function run(fn, successMsg = '') {
    setError('');
    setInfo('');
    setBusy(true);
    try {
      await fn();
      await onChanged();
      if (successMsg) setInfo(successMsg);
    } catch (err) {
      if (err?.status === 401 && onAuthError) {
        onAuthError();
        return;
      }
      setError(err.message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open={open} onOpenChange={(isOpen) => !isOpen && onClose()}>
      <DialogContent
        className="max-w-2xl"
        title="Подключённые аккаунты"
        description="Управляйте интеграциями Telegram, Mattermost и Email"
      >
        <div className="p-5 space-y-5 max-h-[78vh] overflow-y-auto">
          {/* Список текущих аккаунтов */}
          <div className="space-y-2">
            {accounts.length === 0 && (
              <p className="text-xs text-muted-foreground py-2">
                Пока нет подключённых аккаунтов. Добавьте первый ниже.
              </p>
            )}
            {accounts.map((acc) => (
              <div
                key={acc.id}
                className="rounded-xl border border-border bg-muted/40 p-3 space-y-2"
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2 min-w-0">
                    <Badge variant={providerBadgeVariant(acc.provider)}>
                      {acc.provider}
                    </Badge>
                    <span className="text-sm font-medium text-foreground truncate">
                      {acc.accountIdentifier}
                    </span>
                    <Badge variant={acc.status === 'ACTIVE' ? 'success' : 'warning'}>
                      {acc.status}
                    </Badge>
                  </div>
                  <div className="flex items-center gap-1.5 shrink-0">
                    <Button
                      variant="outline"
                      size="xs"
                      disabled={busy}
                      onClick={() =>
                        run(
                          () => api.syncAccount(acc.id),
                          `Чаты ${acc.provider} синхронизированы`
                        )
                      }
                      title="Синхронизировать чаты"
                    >
                      <RefreshCw className={`h-3 w-3 ${busy ? 'animate-spin' : ''}`} />
                      {busy ? 'Sync...' : 'Sync'}
                    </Button>
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      disabled={busy}
                      onClick={() => run(() => api.deleteAccount(acc.id))}
                      title="Отключить"
                      className="text-muted-foreground hover:text-destructive"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </Button>
                  </div>
                </div>

                {acc.provider === 'TELEGRAM' && acc.status === 'WAIT_CODE' && (
                  <div className="flex gap-2 pt-1">
                    <Input
                      type="text"
                      placeholder="Код из Telegram"
                      value={tgCodeMap[acc.id] || ''}
                      onChange={(e) => setTgCodeMap({ ...tgCodeMap, [acc.id]: e.target.value })}
                      className="h-8 text-xs"
                    />
                    <Button
                      size="sm"
                      disabled={busy}
                      onClick={() =>
                        run(() => api.submitTelegramCode(acc.id, tgCodeMap[acc.id] || ''))
                      }
                    >
                      Отправить код
                    </Button>
                  </div>
                )}

                {acc.provider === 'TELEGRAM' && acc.status === 'WAIT_PASSWORD' && (
                  <div className="flex gap-2 pt-1">
                    <Input
                      type="password"
                      placeholder="Облачный пароль 2FA"
                      value={tgPassMap[acc.id] || ''}
                      onChange={(e) => setTgPassMap({ ...tgPassMap, [acc.id]: e.target.value })}
                      className="h-8 text-xs"
                    />
                    <Button
                      size="sm"
                      disabled={busy}
                      onClick={() =>
                        run(() => api.submitTelegramPassword(acc.id, tgPassMap[acc.id] || ''))
                      }
                    >
                      Подтвердить 2FA
                    </Button>
                  </div>
                )}
              </div>
            ))}
          </div>

          <Separator />

          {/* Форма добавления нового аккаунта */}
          <div>
            <Tabs
              value={tab}
              onValueChange={(val) => {
                setTab(val);
                setError('');
              }}
              className="mb-4"
            >
              <TabsList className="grid w-full grid-cols-3">
                <TabsTrigger value="TELEGRAM">
                  <Send className="h-3.5 w-3.5" />
                  Telegram
                </TabsTrigger>
                <TabsTrigger value="MATTERMOST">
                  <Server className="h-3.5 w-3.5" />
                  Mattermost
                </TabsTrigger>
                <TabsTrigger value="EMAIL">
                  <Mail className="h-3.5 w-3.5" />
                  Email
                </TabsTrigger>
              </TabsList>
            </Tabs>

            {tab === 'TELEGRAM' && (
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  run(async () => {
                    await api.startTelegram(phone);
                    setPhone('');
                  });
                }}
                className="flex gap-2"
              >
                <Input
                  type="text"
                  required
                  value={phone}
                  onChange={(e) => setPhone(e.target.value)}
                  placeholder="+79991234567"
                  className="flex-1"
                />
                <Button type="submit" disabled={busy}>
                  Войти в Telegram
                </Button>
              </form>
            )}

            {tab === 'MATTERMOST' && (
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  run(async () => {
                    await api.connectMattermost({ serverUrl: mmUrl, accessToken: mmToken });
                    setMmToken('');
                  });
                }}
                className="space-y-2.5"
              >
                <Input
                  type="url"
                  required
                  value={mmUrl}
                  onChange={(e) => setMmUrl(e.target.value)}
                  placeholder="http://localhost:8065"
                />
                <div className="flex gap-2">
                  <Input
                    type="password"
                    required
                    value={mmToken}
                    onChange={(e) => setMmToken(e.target.value)}
                    placeholder="Personal Access Token"
                    className="flex-1"
                  />
                  <Button type="submit" disabled={busy}>
                    Подключить
                  </Button>
                </div>
              </form>
            )}

            {tab === 'EMAIL' && (
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  run(async () => {
                    await api.connectEmail({
                      email,
                      imapHost,
                      imapPort: Number(imapPort),
                      smtpHost,
                      smtpPort: Number(smtpPort),
                      appPassword,
                    });
                    setAppPassword('');
                  });
                }}
                className="grid grid-cols-2 gap-2.5"
              >
                <Input
                  type="email"
                  required
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  placeholder="user@yandex.ru"
                  className="col-span-2"
                />
                <Input
                  type="text"
                  required
                  value={imapHost}
                  onChange={(e) => setImapHost(e.target.value)}
                  placeholder="imap.yandex.ru"
                />
                <Input
                  type="number"
                  required
                  value={imapPort}
                  onChange={(e) => setImapPort(e.target.value)}
                />
                <Input
                  type="text"
                  required
                  value={smtpHost}
                  onChange={(e) => setSmtpHost(e.target.value)}
                  placeholder="smtp.yandex.ru"
                />
                <Input
                  type="number"
                  required
                  value={smtpPort}
                  onChange={(e) => setSmtpPort(e.target.value)}
                />
                <Input
                  type="password"
                  required
                  value={appPassword}
                  onChange={(e) => setAppPassword(e.target.value)}
                  placeholder="Пароль приложения"
                />
                <Button type="submit" disabled={busy}>
                  Подключить почту
                </Button>
              </form>
            )}
          </div>

          {info && (
            <div className="rounded-lg border border-emerald-500/30 bg-emerald-500/10 px-3 py-2 text-xs text-emerald-700 dark:text-emerald-300">
              {info}
            </div>
          )}
          {error && (
            <div className="rounded-lg border border-destructive/30 bg-destructive/10 px-3 py-2 text-xs text-destructive">
              {error}
            </div>
          )}
        </div>
      </DialogContent>
    </Dialog>
  );
}
