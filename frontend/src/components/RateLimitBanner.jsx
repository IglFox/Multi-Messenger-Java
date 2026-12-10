export default function RateLimitBanner({ provider, rateLimitUntil }) {
  if (!rateLimitUntil) return null;

  return (
    <div className="px-4 py-1.5 bg-amber-500/15 border-b border-amber-400/25 text-xs text-amber-200 flex items-center justify-between gap-2">
      <span>
        Ограничение запросов провайдера {provider}: подгрузка истории на паузе до{' '}
        <strong className="tabular-nums">
          {new Date(rateLimitUntil).toLocaleTimeString([], {
            hour: '2-digit',
            minute: '2-digit',
            second: '2-digit',
          })}
        </strong>
      </span>
    </div>
  );
}
