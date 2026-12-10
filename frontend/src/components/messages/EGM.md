# Message Feed Components (`components/messages`)

## Overview
Decomposed message timeline components handling scroll anchoring, debounced lazy history loading, day dividers, memoized message bubbles, inline edit/delete flows, email sandboxing, and hover action bars.

## Interface
- `[MessageList.jsx:MessageList]` — Timeline container managing `scrollHeight` compensation on prepended history batches, debounced scroll-up `onLoadMore` triggers, thread-reply aggregation/filtering, and active edit/delete message IDs.
- `[MessageItem.jsx:MessageItem]` — `React.memo`-wrapped message bubble rendering sender avatar/name, reply preview, deleted placeholder, inline edit form, sandboxed HTML/plain-text email body with expand/collapse, `[AttachmentList.jsx:AttachmentList]`, delete confirmation bar, and read receipts (`Check`/`CheckCheck`).
- `[MessageActions.jsx:MessageActions]` — Hover/focus action bar for reply, open thread, forward, edit (`canEdit`), and delete (`canDelete`).
- `[DateDivider.jsx:DateDivider]` — Centered date pill formatted via `formatDayLabel`.

## Invariants
- `[MessageList.jsx:MessageList]` never triggers automatic `onLoadMore` when `isLoadingMore`, `historyFullySynced`, `rateLimitUntil`, or `autoLoadBlocked` (e.g., `loadedCount === 0` or `IN_PROGRESS`) is truthy, preventing infinite history-fetch loops.
- `[MessageList.jsx:MessageList]` preserves `el.scrollTop` offset (`el.scrollHeight - prev.height`) inside `useLayoutEffect` when older messages are prepended above the current viewport.
- `[MessageList.jsx:MessageList]` never merges consecutive incoming messages in non-`PRIVATE` chats when either message has a fallback/numeric sender name (`isFallbackSender`).

## Side Effects
- `[MessageList.jsx:MessageList]` reads/mutates `containerRef.current.scrollTop` and calls `endRef.current?.scrollIntoView(...)`.
- `[MessageItem.jsx:MessageItem]` measures sandboxed email `<iframe>` `contentDocument` scroll height on load.

## Verification
- Run: `npm run lint`, `npm run test`, and `npm run build` (from `frontend/`)
