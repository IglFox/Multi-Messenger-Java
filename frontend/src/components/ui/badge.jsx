import { cva } from 'class-variance-authority';
import { cn } from '../../lib/utils.js';

const badgeVariants = cva(
  'inline-flex items-center rounded-md border px-1.5 py-0.5 text-[10px] font-semibold tracking-wide transition-colors',
  {
    variants: {
      variant: {
        default: 'border-transparent bg-primary text-primary-foreground',
        secondary: 'border-transparent bg-secondary text-secondary-foreground',
        outline: 'border-border text-foreground',
        telegram: 'border-sky-500/30 bg-sky-500/12 text-sky-600 dark:text-sky-300',
        mattermost: 'border-indigo-500/30 bg-indigo-500/12 text-indigo-600 dark:text-indigo-300',
        email: 'border-amber-500/30 bg-amber-500/12 text-amber-700 dark:text-amber-300',
        success: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-700 dark:text-emerald-300',
        warning: 'border-amber-500/30 bg-amber-500/15 text-amber-700 dark:text-amber-300',
        destructive: 'border-red-500/30 bg-red-500/15 text-red-700 dark:text-red-300',
      },
    },
    defaultVariants: {
      variant: 'default',
    },
  }
);

export function Badge({ className, variant, ...props }) {
  return <span className={cn(badgeVariants({ variant }), className)} {...props} />;
}

export function providerBadgeVariant(provider) {
  if (provider === 'TELEGRAM') return 'telegram';
  if (provider === 'MATTERMOST') return 'mattermost';
  if (provider === 'EMAIL') return 'email';
  return 'secondary';
}
