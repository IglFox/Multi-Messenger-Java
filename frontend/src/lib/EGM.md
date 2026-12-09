# Library Utilities (`lib`)

## Overview
Shared frontend utilities for Tailwind class-name merging and authenticated media blob caching.

## Interface
- `[utils.js:cn]` — Merges conditional class values via `clsx` and resolves Tailwind CSS utility conflicts via `tailwind-merge`.
- `[mediaCache.js:fetchMediaObjectUrl]`, `[mediaCache.js:clearMediaCache]` — Fetches JWT-protected `/api/files/{id}` resources and caches `blob:` object URLs in an LRU cache (up to 120 entries) with in-flight request deduplication.

## Invariants
- `[utils.js:cn]` accepts arbitrary `clsx`-compatible inputs (strings, arrays, objects, falsy values) and always returns a single string.
- `[mediaCache.js:fetchMediaObjectUrl]` revokes evicted `blob:` URLs via `URL.revokeObjectURL` when exceeding `MAX_CACHE_ENTRIES` (120) and throws an `Error` with `err.status` on non-OK HTTP responses.

## Side Effects
- `[utils.js:cn]` has no side effects (pure function).
- `[mediaCache.js:fetchMediaObjectUrl]` reads `localStorage.getItem('mm_jwt')`, performs `fetch` network requests, and allocates/revokes browser `blob:` URLs.

## Verification
- Run: `npm run build`, `npm run test`, and `npm run lint` (from `frontend/`)
