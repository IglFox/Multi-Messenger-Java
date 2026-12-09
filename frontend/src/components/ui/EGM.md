# UI Primitives (`components/ui`)

## Overview
Reusable, unstyled-primitive-backed UI components built on Radix UI primitives, `class-variance-authority`, and Tailwind CSS utility classes via `cn` (`../../lib/utils.js`). Provides consistent styling, variants, and accessibility primitives for the messenger frontend.

## Interface
- `[avatar.jsx:Avatar]` — Authenticated image avatar (`src` fetched with `Authorization: Bearer` and cached in `avatarBlobCache`) with deterministic color-hashed initials fallback (`size`: `'xs' | 'sm' | 'md' | 'lg'`) and live `status` dot (`ONLINE`, `AWAY`, `DND`, `RECENTLY`, `OFFLINE`).
- `[badge.jsx:Badge]`, `[badge.jsx:providerBadgeVariant]` — Status and messenger provider badges (`default`, `secondary`, `outline`, `telegram`, `mattermost`, `email`, `success`, `warning`, `destructive`).
- `[button.jsx:Button]` — Forward-ref button with `variant` and `size` CVA presets.
- `[dialog.jsx:Dialog]`, `[dialog.jsx:DialogTrigger]`, `[dialog.jsx:DialogClose]`, `[dialog.jsx:DialogContent]` — Radix Dialog wrapper with portal, backdrop overlay, and optional header (`title`, `description`).
- `[dropdown-menu.jsx:DropdownMenu]`, `[dropdown-menu.jsx:DropdownMenuTrigger]`, `[dropdown-menu.jsx:DropdownMenuContent]`, `[dropdown-menu.jsx:DropdownMenuItem]`, `[dropdown-menu.jsx:DropdownMenuSeparator]`, `[dropdown-menu.jsx:DropdownMenuLabel]` — Radix DropdownMenu wrappers.
- `[input.jsx:Input]` — Forward-ref styled `<input>` element.
- `[separator.jsx:Separator]` — Radix Separator supporting `horizontal` and `vertical` orientations.
- `[tabs.jsx:Tabs]`, `[tabs.jsx:TabsList]`, `[tabs.jsx:TabsTrigger]`, `[tabs.jsx:TabsContent]` — Radix Tabs wrappers.
- `[textarea.jsx:Textarea]` — Forward-ref non-resizable `<textarea>` element.
- `[tooltip.jsx:TooltipProvider]`, `[tooltip.jsx:Tooltip]` — Radix Tooltip wrapper with `250ms` delay; renders `children` directly when `content` is falsy.

## Invariants
- All components merge caller `className` with base/variant classes using `cn` from `../../lib/utils.js`.
- `[tooltip.jsx:Tooltip]` requires an ancestor `[tooltip.jsx:TooltipProvider]` when `content` is provided; if `content` is falsy, it short-circuits and returns `children` unwrapped.
- `[avatar.jsx:Avatar]` always renders at least `'?'` if `name` is empty or whitespace-only, and hashes the trimmed name deterministically into `AVATAR_COLORS`.
- `[badge.jsx:providerBadgeVariant]` maps `'TELEGRAM'`, `'MATTERMOST'`, and `'EMAIL'` to their respective badge variants and falls back to `'secondary'` for unknown providers.

## Side Effects
- `[dialog.jsx:DialogContent]`, `[dropdown-menu.jsx:DropdownMenuContent]`, and `[tooltip.jsx:Tooltip]` render into `document.body` via Radix Portals.
- `[avatar.jsx:Avatar]` reads `mm_jwt` from `localStorage`, performs authenticated `fetch(src)` requests, creates `URL.createObjectURL(blob)` URLs, and caches them in module-level `avatarBlobCache` (`Map`).

## Verification
- Run: `npm run build`, `npm run test`, and `npm run lint` (from `frontend/`)
