const TOKEN_KEY = 'mm_jwt';
const USER_KEY = 'mm_user';

export function getSavedAuth() {
  const token = localStorage.getItem(TOKEN_KEY);
  const rawUser = localStorage.getItem(USER_KEY);
  if (!token || !rawUser) return null;
  try {
    return { token, user: JSON.parse(rawUser) };
  } catch {
    return null;
  }
}

export function saveAuth(token, user) {
  localStorage.setItem(TOKEN_KEY, token);
  localStorage.setItem(USER_KEY, JSON.stringify(user));
}

export function clearAuth() {
  localStorage.removeItem(TOKEN_KEY);
  localStorage.removeItem(USER_KEY);
}

async function request(path, options = {}) {
  const token = localStorage.getItem(TOKEN_KEY);
  const headers = { ...(options.headers || {}) };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  if (options.body && !(options.body instanceof FormData) && !headers['Content-Type']) {
    headers['Content-Type'] = 'application/json';
  }

  const res = await fetch(path, { ...options, headers });
  if (res.status === 204) return null;

  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = { message: text };
  }

  if (!res.ok) {
    const err = new Error(data?.message || data?.error || `HTTP ${res.status}`);
    err.status = res.status;
    throw err;
  }
  return data;
}

export function getFileDownloadUrl(id) {
  return `/api/files/${id}`;
}

export const api = {
  register: (payload) => request('/api/auth/register', { method: 'POST', body: JSON.stringify(payload) }),
  login: (payload) => request('/api/auth/login', { method: 'POST', body: JSON.stringify(payload) }),
  listAccounts: () => request('/api/accounts'),
  startTelegram: (phone) => request('/api/accounts/telegram/start', { method: 'POST', body: JSON.stringify({ phone }) }),
  submitTelegramCode: (id, code) => request(`/api/accounts/telegram/${id}/code`, { method: 'POST', body: JSON.stringify({ code }) }),
  submitTelegramPassword: (id, password) => request(`/api/accounts/telegram/${id}/password`, { method: 'POST', body: JSON.stringify({ password }) }),
  connectMattermost: (payload) => request('/api/accounts/mattermost', { method: 'POST', body: JSON.stringify(payload) }),
  connectEmail: (payload) => request('/api/accounts/email', { method: 'POST', body: JSON.stringify(payload) }),
  syncAccount: (id) => request(`/api/accounts/${id}/sync`, { method: 'POST' }),
  deleteAccount: (id) => request(`/api/accounts/${id}`, { method: 'DELETE' }),
  listChats: (provider) => request(provider ? `/api/chats?provider=${provider}` : '/api/chats'),
  getMessages: (chatId, limit = 50) => request(`/api/chats/${chatId}/messages?limit=${limit}`),
  sendMessage: (chatId, payload) => request(`/api/chats/${chatId}/messages`, { method: 'POST', body: JSON.stringify(payload) }),
  uploadFile: (messageId, file) => {
    const formData = new FormData();
    formData.append('messageId', String(messageId));
    formData.append('file', file);
    return request('/api/files', { method: 'POST', body: formData });
  },
  downloadFile: async (idOrUrl, fileName) => {
    const url =
      typeof idOrUrl === 'string' && idOrUrl.startsWith('/')
        ? idOrUrl
        : getFileDownloadUrl(idOrUrl);
    const token = localStorage.getItem(TOKEN_KEY);
    const headers = token ? { Authorization: `Bearer ${token}` } : {};
    const res = await fetch(url, { headers });
    if (!res.ok) {
      let msg = `HTTP ${res.status}`;
      try {
        const data = await res.json();
        msg = data?.message || data?.error || msg;
      } catch {
        // ignore non-JSON error response
      }
      const err = new Error(msg);
      err.status = res.status;
      throw err;
    }
    const blob = await res.blob();
    const objectUrl = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = objectUrl;
    a.download = fileName || 'attachment';
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(objectUrl);
  },
  forwardMessage: (messageId, targetChatId) => request(`/api/messages/${messageId}/forward`, { method: 'POST', body: JSON.stringify({ targetChatId }) }),
  searchMessages: (q) => request(`/api/messages/search?q=${encodeURIComponent(q)}`),
};
