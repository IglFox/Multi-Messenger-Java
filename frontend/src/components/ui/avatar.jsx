import { useEffect, useState } from 'react';
import { cn } from '../../lib/utils.js';

const AVATAR_COLORS = [
  'bg-sky-600 text-white',
  'bg-emerald-600 text-white',
  'bg-indigo-600 text-white',
  'bg-amber-600 text-white',
  'bg-rose-600 text-white',
  'bg-teal-600 text-white',
  'bg-violet-600 text-white',
];

const STATUS_DOT_CLASS = {
  ONLINE: 'bg-emerald-500',
  AWAY: 'bg-amber-400',
  DND: 'bg-rose-500',
  RECENTLY: 'bg-emerald-400/75',
  OFFLINE: 'bg-zinc-400',
};

const avatarBlobCache = new Map();

function hashName(name) {
  let h = 0;
  for (let i = 0; i < name.length; i++) {
    h = (h * 31 + name.charCodeAt(i)) | 0;
  }
  return Math.abs(h);
}

export function Avatar({ name = '?', src = null, status = null, size = 'md', className }) {
  const [blobUrl, setBlobUrl] = useState(() => (src ? avatarBlobCache.get(src) || null : null));
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    setFailed(false);
    if (!src) {
      setBlobUrl(null);
      return;
    }
    const cached = avatarBlobCache.get(src);
    if (cached) {
      setBlobUrl(cached);
      return;
    }
    let cancelled = false;
    const token = localStorage.getItem('mm_jwt');
    fetch(src, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    })
      .then((res) => {
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        return res.blob();
      })
      .then((blob) => {
        if (cancelled) return;
        const url = URL.createObjectURL(blob);
        avatarBlobCache.set(src, url);
        setBlobUrl(url);
      })
      .catch(() => {
        if (!cancelled) setFailed(true);
      });
    return () => {
      cancelled = true;
    };
  }, [src]);

  const clean = (name || '?').trim();
  const initials =
    clean
      .split(/\s+/)
      .slice(0, 2)
      .map((p) => p[0]?.toUpperCase() ?? '')
      .join('') || '?';

  const colorClass = AVATAR_COLORS[hashName(clean) % AVATAR_COLORS.length];
  const sizeClass =
    size === 'xs'
      ? 'h-5 w-5 text-[10px]'
      : size === 'sm'
        ? 'h-8 w-8 text-xs'
        : size === 'lg'
          ? 'h-14 w-14 text-base'
          : 'h-10 w-10 text-xs';

  const dotSizeClass = size === 'xs' ? 'h-1.5 w-1.5 ring-1' : size === 'sm' ? 'h-2 w-2 ring-2' : 'h-2.5 w-2.5 ring-2';
  const dotColor = status ? STATUS_DOT_CLASS[status] : null;

  return (
    <div
      className={cn(
        'relative inline-flex shrink-0 items-center justify-center rounded-full font-semibold select-none',
        !blobUrl || failed ? colorClass : 'bg-muted',
        sizeClass,
        className
      )}
    >
      {blobUrl && !failed ? (
        <img
          src={blobUrl}
          alt={clean}
          onError={() => setFailed(true)}
          className="h-full w-full rounded-full object-cover"
        />
      ) : (
        initials
      )}
      {dotColor && (
        <span
          className={cn(
            'absolute bottom-0 right-0 rounded-full ring-card',
            dotSizeClass,
            dotColor
          )}
        />
      )}
    </div>
  );
}
