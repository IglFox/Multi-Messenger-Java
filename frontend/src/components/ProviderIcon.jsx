import { cn } from '../lib/utils.js';

export function ProviderIcon({ provider, className = 'h-3 w-3' }) {
  if (provider === 'TELEGRAM') {
    return (
      <svg viewBox="0 0 24 24" fill="currentColor" className={cn(className)} aria-hidden="true">
        <path d="M21.9 4.6c.3-1.2-.9-2.2-2-1.7L2.6 9.9c-1.2.5-1.1 2.2.1 2.6l4.4 1.4 1.7 5.3c.3 1 1.6 1.3 2.3.5l2.5-2.6 4.7 3.5c.9.7 2.2.2 2.5-.9l3.1-15.1Zm-4.2 3.1-7.8 6.9-.3 3.1-1.3-4.1 9.4-5.9Z" />
      </svg>
    );
  }
  if (provider === 'MATTERMOST') {
    return (
      <svg viewBox="0 0 24 24" fill="currentColor" className={cn(className)} aria-hidden="true">
        <path d="M12 2a10 10 0 1 0 9.5 13.1.8.8 0 0 0-1.5-.5A8.4 8.4 0 1 1 14.4 3.9a.8.8 0 0 0 .5-1.5A10 10 0 0 0 12 2Zm3.1 3.7a1.1 1.1 0 0 0-1.5.4l-2.9 5.5a2.6 2.6 0 1 0 4.5 2.4l.3-7.2a1.1 1.1 0 0 0-.4-1.1Z" />
      </svg>
    );
  }
  // EMAIL
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.1" strokeLinecap="round" strokeLinejoin="round" className={cn(className)} aria-hidden="true">
      <rect x="3" y="5" width="18" height="14" rx="3" />
      <path d="m4 7 8 6 8-6" />
    </svg>
  );
}
