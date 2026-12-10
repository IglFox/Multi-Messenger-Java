import { formatDayLabel } from '../../lib/format.js';

export default function DateDivider({ date }) {
  return (
    <div className="flex items-center justify-center my-4">
      <span className="rounded-full border border-border bg-card/90 px-3.5 py-1 text-[11px] font-medium text-muted-foreground shadow-xs">
        {formatDayLabel(date)}
      </span>
    </div>
  );
}
