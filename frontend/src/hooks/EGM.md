# Frontend Hooks (`frontend/src/hooks`)

## Overview
Custom React hooks extracted from `App.jsx` to encapsulate theme persistence, JWT authentication & browser activity reporting, chat/message/pagination/read-state orchestration, and STOMP WebSocket lifecycle.

## Interface
- `[useTheme.js:useTheme]` — Manages `mm_theme` (`'light' | 'dark'`) in `localStorage` and toggles `.dark` on `document.documentElement`.
- `[useAuth.js:useAuth]` — Manages `auth` state (`mm_jwt`, `mm_user`), `sessionEpochRef`, `syncedTokenRef`, `handleLogout`, and browser tab activity reporting (`ACTIVE`, `IDLE` after 12s inactivity, `OFFLINE` on `pagehide` with `keepalive`) via `api.reportActivity`.
- `[useChats.js:useChats]` — Manages `accounts`, `chats`, `selectedAccountId`, `selectedChat`, `messages`, `unreadChatIds`, `hasMoreMessages`, `isLoadingMore`, `autoLoadBlocked`, `activeRateLimitUntil`, `handleLoadOlder`, `markChatAsRead` (1.5s debounce when visible), `handleEditMessage`, `handleDeleteMessage`, `handleForwardMessage`, `handleChangePresence`, and STOMP event handlers (`handleStompMessage`, `handleStompChatUpdate`, `handleStompAccountStatus`, `handleStompPresence`).
- `[useStomp.js:useStomp]` — Activates and deactivates `createStompClient` on `token` changes while keeping handler callbacks fresh via `handlersRef`, returning `{ wsConnected }`.

## Invariants
- `[useAuth.js:useAuth]` increments `sessionEpochRef` on logout so in-flight async requests from a prior session cannot mutate state after logout or re-login.
- `[useChats.js:useChats]` reverses `api.getMessages` responses to chronological order, deduplicates messages by `id`, and guards `handleLoadOlder` against chat-switch races via `selectedChatIdRef`.
- `[useStomp.js:useStomp]` stores handlers in `handlersRef` so callback identity changes do not tear down and recreate the WebSocket connection.

## Side Effects
- `[useTheme.js:useTheme]` mutates `document.documentElement.classList` and writes `mm_theme` in `localStorage`.
- `[useAuth.js:useAuth]` attaches `mousemove`, `keydown`, `mousedown`, `touchstart`, `focus`, `visibilitychange`, and `pagehide` listeners and sends `POST /api/accounts/presence`.
- `[useChats.js:useChats]` issues REST calls via `api.*` and manages debounce/cooldown timers.
- `[useStomp.js:useStomp]` opens and closes a persistent `/ws` STOMP connection.

## Verification
- Run: `npm run build`, `npm run test`, and `npm run lint` (from `frontend/`)
