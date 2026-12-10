# Frontend Hooks (`frontend/src/hooks`)

## Overview
Custom React hooks encapsulating theme persistence, JWT authentication & browser activity reporting, account state & rate limits, message search, composer drafts, chat/message/pagination/read-state orchestration, and STOMP WebSocket lifecycle.

## Interface
- `[useTheme.js:useTheme]` — Manages `mm_theme` (`'light' | 'dark'`) in `localStorage` and toggles `.dark` on `document.documentElement`.
- `[useAuth.js:useAuth]` — Manages `auth` state (`mm_jwt`, `mm_user`), `sessionEpochRef`, `syncedTokenRef`, `logout` (calling `clearMediaCache()`), and browser tab activity reporting (`ACTIVE`, `IDLE` after 12s inactivity, `OFFLINE` on `pagehide` with `keepalive`) via `api.reportActivity`.
- `[useAccounts.js:useAccounts]` — Manages `accounts`, `selectedAccountId`, `activeAccount`, `activeRateLimitUntil` (with expiration tick timer), `setAccountRateLimit`, `handleChangeAccountPresence`, and `handleStompAccountStatus` (`/user/queue/accounts`).
- `[useChatSearch.js:useChatSearch]` — Manages `searchQuery`, `searchResults`, `handleSearch`, and `resetSearchState`.
- `[useComposer.js:useComposer]` — Manages main and thread composer drafts (`draftBody`, `draftSubject`, `draftAttachments`, `threadDraftBody`, `threadDraftAttachments`, `replyingTo`), sending/error states, and `handleSend`/`handleThreadSend` with automatic reset on `selectedChat?.id` change.
- `[useChats.js:useChats]` — Composes `useAccounts` and `useChatSearch`, managing `allChats`, `visibleChats`, `selectedChat`, `messages`, `unreadChatIds`, `hasMoreMessages`, `isLoadingMore`, `autoLoadBlocked`, `handleLoadOlder`, `markChatAsRead` (1.5s debounce when visible), `sendMessageWithAttachments`, `handleEditMessage`, `handleDeleteMessage`, `handleForwardMessage`, and STOMP event handlers (`handleStompMessage`, `handleStompChatUpdate`, `handleStompAccountStatus`, `handleStompPresence`).
- `[useStomp.js:useStomp]` — Activates and deactivates `createStompClient` on `token` changes while keeping handler callbacks fresh via `handlersRef`, returning `{ wsConnected }`.

## Invariants
- `[useAuth.js:useAuth]` increments `sessionEpochRef` and calls `clearMediaCache()` on `logout` so in-flight async requests and cached object URLs from a prior session cannot leak across sessions.
- `[useChats.js:useChats]` reverses `api.getMessages` responses to chronological order, deduplicates messages by both `id` and `externalMessageId`, sorts `allChats` by `lastMessageAt` on incoming STOMP messages, and guards `handleLoadOlder` against chat-switch races via `selectedChatIdRef`.
- `[useStomp.js:useStomp]` stores handlers in `handlersRef` so callback identity changes do not tear down and recreate the WebSocket connection.

## Side Effects
- `[useTheme.js:useTheme]` mutates `document.documentElement.classList` and writes `mm_theme` in `localStorage`.
- `[useAuth.js:useAuth]` attaches `visibilitychange`, `focus`, `blur`, and `pagehide` listeners, sends `POST /api/accounts/presence`, and clears `mediaCache` on logout.
- `[useChats.js:useChats]`, `[useAccounts.js:useAccounts]`, and `[useChatSearch.js:useChatSearch]` issue REST calls via `api.*` and manage debounce/cooldown timers.
- `[useStomp.js:useStomp]` opens and closes a persistent `/ws` STOMP connection.

## Verification
- Run: `npm run lint`, `npm run test`, and `npm run build` (from `frontend/`)
