import { useState } from 'react';
import { MessageSquare } from 'lucide-react';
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
    <div className="min-h-screen flex items-center justify-center bg-muted/40 px-4">
      <div className="w-full max-w-sm rounded-2xl border border-border bg-card p-6 shadow-xl">
        <div className="flex items-center gap-3 mb-6">
          <div className="h-10 w-10 rounded-xl bg-primary/12 border border-primary/25 flex items-center justify-center text-primary">
            <MessageSquare className="h-5 w-5" />
          </div>
          <div>
            <h1 className="text-base font-bold text-foreground">Multi-Messenger</h1>
            <p className="text-xs text-muted-foreground">Telegram • Mattermost • Email</p>
          </div>
        </div>

        <Tabs
          value={mode}
          onValueChange={(val) => {
            setMode(val);
            setError('');
          }}
          className="mb-5"
        >
          <TabsList className="grid w-full grid-cols-2">
            <TabsTrigger value="login">Вход</TabsTrigger>
            <TabsTrigger value="register">Регистрация</TabsTrigger>
          </TabsList>
        </Tabs>

        <form onSubmit={handleSubmit} className="space-y-3.5">
          {mode === 'register' ? (
            <>
              <div>
                <label className="block text-xs font-medium text-muted-foreground mb-1">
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
              <div>
                <label className="block text-xs font-medium text-muted-foreground mb-1">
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
            <div>
              <label className="block text-xs font-medium text-muted-foreground mb-1">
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

          <div>
            <label className="block text-xs font-medium text-muted-foreground mb-1">
              Пароль
            </label>
            <Input
              type="password"
              required
              minLength={6}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="••••••"
            />
          </div>

          {error && (
            <div className="rounded-lg border border-destructive/30 bg-destructive/10 px-3 py-2 text-xs text-destructive">
              {error}
            </div>
          )}

          <Button type="submit" disabled={loading} className="w-full">
            {loading ? 'Загрузка...' : mode === 'login' ? 'Войти' : 'Создать аккаунт'}
          </Button>
        </form>
      </div>
    </div>
  );
}
