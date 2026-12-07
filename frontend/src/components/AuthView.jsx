import { useState } from 'react';
import { MessageSquare, ShieldCheck, Layers, Zap } from 'lucide-react';
import { api, saveAuth } from '../api.js';
import { Button } from './ui/button.jsx';
import { Input } from './ui/input.jsx';
import { Tabs, TabsList, TabsTrigger } from './ui/tabs.jsx';

export default function AuthView({ onAuthenticated }) {
  const [mode, setMode] = useState('login');
  const [username, setUsername] = useState('');
  const [email, setEmail] = useState('');
  const [login, setLogin] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);

  async function handleSubmit(e) {
    e.preventDefault();
    setError('');
    setLoading(true);
    try {
      if (mode === 'register') {
        await api.register({ username, email, password });
        const auth = await api.login({ login: username, password });
        saveAuth(auth.accessToken, { userId: auth.userId, username: auth.username });
        onAuthenticated({ token: auth.accessToken, user: { userId: auth.userId, username: auth.username } });
      } else {
        const auth = await api.login({ login, password });
        saveAuth(auth.accessToken, { userId: auth.userId, username: auth.username });
        onAuthenticated({ token: auth.accessToken, user: { userId: auth.userId, username: auth.username } });
      }
    } catch (err) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="min-h-dvh glass-backdrop text-foreground flex items-center justify-center p-4 sm:p-8">
      <div className="w-full max-w-4xl grid grid-cols-1 lg:grid-cols-2 glass-panel rounded-3xl overflow-hidden">
        {/* Left editorial / product context panel */}
        <div className="hidden lg:flex flex-col justify-between border-r border-border bg-muted/25 p-10">
          <div className="flex items-center gap-2.5">
            <div className="h-8 w-8 rounded-full bg-gradient-to-br from-sky-400 to-blue-600 text-white flex items-center justify-center shadow-sm shadow-blue-500/30">
              <MessageSquare className="h-4 w-4" strokeWidth={2} />
            </div>
            <span className="text-sm font-semibold tracking-tight">Multi-Messenger</span>
          </div>

          <div className="max-w-md space-y-6">
            <h1 className="text-3xl font-semibold tracking-tight leading-[1.15] text-foreground">
              Все рабочие и личные диалоги в одном месте.
            </h1>
            <p className="text-sm leading-relaxed text-muted-foreground">
              Подключайте Telegram, Mattermost и Email через единый интерфейс без переключения между окнами.
            </p>

            <div className="space-y-3 pt-4 border-t border-border">
              <div className="flex items-center gap-3 text-xs text-muted-foreground">
                <Layers className="h-4 w-4 text-primary shrink-0" strokeWidth={1.75} />
                <span>Единая лента каналов, личных чатов и почтовых тредов</span>
              </div>
              <div className="flex items-center gap-3 text-xs text-muted-foreground">
                <Zap className="h-4 w-4 text-primary shrink-0" strokeWidth={1.75} />
                <span>Мгновенная синхронизация сообщений по WebSocket</span>
              </div>
              <div className="flex items-center gap-3 text-xs text-muted-foreground">
                <ShieldCheck className="h-4 w-4 text-primary shrink-0" strokeWidth={1.75} />
                <span>Шифрование токенов доступа AES-256-GCM на сервере</span>
              </div>
            </div>
          </div>

          <p className="text-xs text-muted-foreground">
            Telegram, Mattermost, IMAPS / SMTP
          </p>
        </div>

        {/* Right auth form */}
        <div className="flex items-center justify-center px-6 py-10 sm:px-10">
          <div className="w-full max-w-sm space-y-6">
          <div className="flex items-center gap-2.5 lg:hidden">
            <div className="h-8 w-8 rounded-lg bg-primary text-primary-foreground flex items-center justify-center">
              <MessageSquare className="h-4 w-4" strokeWidth={2} />
            </div>
            <span className="text-base font-semibold tracking-tight">Multi-Messenger</span>
          </div>

          <div className="space-y-1">
            <h2 className="text-2xl font-semibold tracking-tight text-foreground">
              {mode === 'login' ? 'Вход в аккаунт' : 'Регистрация'}
            </h2>
            <p className="text-xs text-muted-foreground">
              {mode === 'login'
                ? 'Введите логин или email для продолжения'
                : 'Создайте учётную запись для подключения мессенджеров'}
            </p>
          </div>

          <Tabs
            value={mode}
            onValueChange={(val) => {
              setMode(val);
              setError('');
            }}
          >
            <TabsList className="grid w-full grid-cols-2">
              <TabsTrigger value="login">Вход</TabsTrigger>
              <TabsTrigger value="register">Регистрация</TabsTrigger>
            </TabsList>
          </Tabs>

          <form onSubmit={handleSubmit} className="space-y-4">
            {mode === 'register' ? (
              <>
                <div className="space-y-1.5">
                  <label className="block text-xs font-medium text-foreground">
                    Username
                  </label>
                  <Input
                    type="text"
                    required
                    value={username}
                    onChange={(e) => setUsername(e.target.value)}
                    placeholder="ivan"
                  />
                </div>
                <div className="space-y-1.5">
                  <label className="block text-xs font-medium text-foreground">
                    Email
                  </label>
                  <Input
                    type="email"
                    required
                    value={email}
                    onChange={(e) => setEmail(e.target.value)}
                    placeholder="ivan@example.com"
                  />
                </div>
              </>
            ) : (
              <div className="space-y-1.5">
                <label className="block text-xs font-medium text-foreground">
                  Логин или Email
                </label>
                <Input
                  type="text"
                  required
                  value={login}
                  onChange={(e) => setLogin(e.target.value)}
                  placeholder="ivan"
                />
              </div>
            )}

            <div className="space-y-1.5">
              <label className="block text-xs font-medium text-foreground">
                Пароль
              </label>
              <Input
                type="password"
                required
                minLength={6}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="Минимум 6 символов"
              />
            </div>

            {error && (
              <div className="rounded-lg border border-destructive/30 bg-destructive/10 px-3 py-2 text-xs text-destructive">
                {error}
              </div>
            )}

            <Button type="submit" disabled={loading} className="w-full rounded-full">
              {loading ? 'Загрузка...' : mode === 'login' ? 'Войти' : 'Создать аккаунт'}
            </Button>
          </form>
          </div>
        </div>
      </div>
    </div>
  );
}
