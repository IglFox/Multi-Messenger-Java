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

function hashName(name) {
  let h = 0;
  for (let i = 0; i < name.length; i++) {
    h = (h * 31 + name.charCodeAt(i)) | 0;
  }
  return Math.abs(h);
}

export function Avatar({ name = '?', size = 'md', className }) {
  const clean = (name || '?').trim();
  const initials = clean
    .split(/\s+/)
    .slice(0, 2)
    .map((p) => p[0]?.toUpperCase() ?? '')
    .join('') || '?';

  const colorClass = AVATAR_COLORS[hashName(clean) % AVATAR_COLORS.length];
  const sizeClass =
    size === 'xs'
      ? 'h-5 w-5 text-[10px]'
      : size === 'sm'
        ? 'h-7 w-7 text-xs'
        : size === 'lg'
          ? 'h-9 w-9 text-sm'
          : 'h-8 w-8 text-xs';

  return (
    <div
      className={cn(
        'inline-flex shrink-0 items-center justify-center rounded-full font-semibold select-none',
        colorClass,
        sizeClass,
        className
      )}
    >
      {initials}
    </div>
  );
}
