# Library Utilities (`lib`)

## Overview
Shared frontend utilities for Tailwind class-name merging, pure formatting/sender-resolution helpers, and authenticated media blob caching.

## Interface
- `[utils.js:cn]` — Merges conditional class values via `clsx` and resolves Tailwind CSS utility conflicts via `tailwind-merge`.
- `[format.js:formatPresenceLabel]`, `[format.js:formatDayLabel]`, `[format.js:sameDay]`, `[format.js:formatTime]`, `[format.js:formatFileSize]`, `[format.js:pluralizeReplies]`, `[format.js:isFallbackSender]`, `[format.js:resolveSenderName]`, `[format.js:formatMessagePreview]` — Pure formatting and sender/preview helpers shared across components and hooks.
- `[mediaCache.js:MAX_CACHE_ENTRIES]`, `[mediaCache.js:fetchMediaObjectUrl]`, `[mediaCache.js:clearMediaCache]` — Fetches JWT-protected `/api/files/{id}` resources and caches `blob:` object URLs in an LRU cache (up to 120 entries) with in-flight request deduplication and epoch-guarded cleanup.

## Invariants
- `[utils.js:cn]` and all functions in `[format.js]` are pure (no side effects).
- `[mediaCache.js:fetchMediaObjectUrl]` deduplicates concurrent requests for the same URL, revokes evicted `blob:` URLs via `URL.revokeObjectURL` when exceeding `MAX_CACHE_ENTRIES` (120), revokes in-flight results if `clearMediaCache()` was called before completion, and throws an `Error` with `err.status` on non-OK HTTP responses.

## Side Effects
- `[mediaCache.js:fetchMediaObjectUrl]` / `[mediaCache.js:clearMediaCache]` read `localStorage.getItem('mm_jwt')`, perform `fetch` network requests, and allocate/revoke browser `blob:` URLs.

## Verification
- Run: `npm run lint`, `npm run test`, and `npm run build` (from `frontend/`)
