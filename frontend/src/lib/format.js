export function formatPresenceLabel(status, lastSeenAt) {
  if (!status || status === 'UNKNOWN') return null;
  if (status === 'ONLINE') return 'онлайн';
  if (status === 'AWAY') return 'отошёл';
  if (status === 'DND') return 'не беспокоить';
  if (status === 'RECENTLY') return 'недавно в сети';
  if (status === 'OFFLINE') {
    if (lastSeenAt) {
      const d = new Date(lastSeenAt);
      return `был(а) в сети ${d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}`;
    }
    return 'не в сети';
  }
  return null;
}

export function formatDayLabel(iso) {
  const d = new Date(iso);
  const now = new Date();
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const msgDay = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  const diffDays = Math.round((today - msgDay) / 86400000);
  if (diffDays === 0) return 'Сегодня';
  if (diffDays === 1) return 'Вчера';
  return d.toLocaleDateString('ru-RU', { day: 'numeric', month: 'long', year: 'numeric' });
}

export function sameDay(a, b) {
  const da = new Date(a);
  const db = new Date(b);
  return (
    da.getFullYear() === db.getFullYear() &&
    da.getMonth() === db.getMonth() &&
    da.getDate() === db.getDate()
  );
}

export function formatTime(iso) {
  return new Date(iso).toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function formatFileSize(bytes) {
  if (bytes == null || Number.isNaN(Number(bytes))) return '';
  const size = Number(bytes);
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
  if (size < 1024 * 1024 * 1024) return `${(size / (1024 * 1024)).toFixed(1)} MB`;
  return `${(size / (1024 * 1024 * 1024)).toFixed(1)} GB`;
}

export function pluralizeReplies(count) {
  const mod10 = count % 10;
  const mod100 = count % 100;
  if (mod10 === 1 && mod100 !== 11) return 'ответ';
  if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return 'ответа';
  return 'ответов';
}

export function isFallbackSender(raw) {
  const trimmed = raw?.trim();
  return !trimmed || /^Telegram #-?\d+$/i.test(trimmed) || /^-?\d+$/.test(trimmed);
}

export function resolveSenderName(msg, chatTitle, chatType, currentUsername) {
  if (msg.direction === 'OUTGOING') {
    return currentUsername || 'Вы';
  }
  if (!isFallbackSender(msg.senderName)) {
    return msg.senderName.trim();
  }
  if (chatType === 'PRIVATE' && chatTitle) {
    return chatTitle;
  }
  return 'Участник';
}

export function formatMessagePreview(msg) {
  if (!msg) return null;
  const rawPreview = msg.deletedAt
    ? 'Сообщение удалено'
    : (msg.body || msg.subject || '').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
  const previewText = rawPreview || (msg.attachments?.length ? 'Вложение' : '');
  if (!previewText) return null;
  const prefix = msg.direction === 'OUTGOING' && !msg.deletedAt ? 'Вы: ' : '';
  const clipped = previewText.length > 90 ? `${previewText.slice(0, 89)}…` : previewText;
  return `${prefix}${clipped}`;
}
