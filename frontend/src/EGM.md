# Frontend Application (`frontend/src`)

## Overview
React 19 single-page application for the Multi-Messenger unified inbox (Telegram, Mattermost, Email). Coordinates JWT authentication, REST API communication, real-time STOMP-over-WebSocket updates, theme persistence, multi-provider chat navigation, message composition with attachments, threads, forwarding, and global search.

## Interface
- `[main.jsx]` — Mounts `[App.jsx:App]` wrapped in `[ErrorBoundary.jsx:ErrorBoundary]` inside React `StrictMode` on `#root` and imports `./index.css`.
- `[App.jsx:App]` — Root application shell composing `useTheme`, `useAuth`, `useChats`, `useComposer`, and `useStomp` hooks, dual-tab inspector state (`inspectorOpen`, `inspectorTab`), search results, and modals.
- `[api.js:getSavedAuth]`, `[api.js:saveAuth]`, `[api.js:clearAuth]` — JWT (`mm_jwt`) and user (`mm_user`) persistence helpers in `localStorage`.
- `[api.js:getFileDownloadUrl]`, `[api.js:api]` — REST client covering auth (`/api/auth/*`), accounts (`/api/accounts/*`, `updateAccountPresence`, `reportActivity`), chats (`/api/chats/*`, `loadChatHistory`, `markChatAsRead`), messages (`/api/messages/*`, `editMessage`, `deleteMessage`), and file/avatar upload & download (`/api/files/*`, `api.downloadFile(idOrUrl, fileName)`).
- `[stomp.js:createStompClient]` — Configures and activates a `@stomp/stompjs` `Client` on `/ws` with Bearer auth, subscribing to `/user/queue/messages`, `/user/queue/chats`, `/user/queue/accounts`, and `/user/queue/presence`.
- Subdirectories:
  - `./hooks/EGM.md` — Stateful React hooks (`useTheme`, `useAuth`, `useAccounts`, `useChatSearch`, `useComposer`, `useChats`, `useStomp`) managing auth/activity, accounts/rate-limits, search, composer drafts, chats/pagination/read-state, STOMP lifecycle, and theme.
  - `./components/EGM.md` — Domain UI components (auth, sidebar, header, banners, message feed in `./components/messages/EGM.md`, composer, threads, modals, top bar).
  - `./lib/EGM.md` — Shared class-name utility (`cn`), pure formatters (`format.js`), and LRU media blob cache (`mediaCache.js`).

## Invariants
- `[api.js:api]` attaches `Authorization: Bearer <mm_jwt>` from `localStorage` on every request when present, and skips setting `Content-Type: application/json` when `options.body` is a `FormData` instance.
- `[App.jsx:App]` and `[hooks/useAuth.js:useAuth]` force logout (`logout`) on any `401` API response or STOMP auth error (`onStompError` matching `/401|unauth|jwt|expired|denied/i` in `[stomp.js:createStompClient]`), clearing `mm_jwt`, `mm_user`, and `mediaCache`, and resetting all in-memory chat/message/composer state.
- `[hooks/useChats.js:useChats]` reverses messages returned by `[api.js:api.getMessages]` (`[...list].reverse()`) so they render chronologically oldest-to-newest, deduplicates incoming STOMP/sent messages by `id` and `externalMessageId`, sorts `allChats` by `lastMessageAt` on incoming STOMP messages, and keeps `selectedChatIdRef` synchronized with `selectedChat?.id` so STOMP callbacks only append incoming messages to the currently active chat.
- `[stomp.js:createStompClient]` uses `wss:` when `window.location.protocol === 'https:'` and `ws:` otherwise, with `reconnectDelay: 5000`.

## Side Effects
- `localStorage` reads/writes for `mm_jwt`, `mm_user` (`[api.js:saveAuth]`, `[api.js:clearAuth]`), and `mm_theme` (`[hooks/useTheme.js:useTheme]`).
- DOM class mutation on `document.documentElement` (`dark` class toggle in `[hooks/useTheme.js:useTheme]`) and temporary `<a download>` element creation/removal + `URL.createObjectURL`/`revokeObjectURL` in `[api.js:api.downloadFile]` and `[lib/mediaCache.js]`.
- Network calls via `fetch` to `/api/*` and persistent WebSocket connection to `/ws`.

## Verification
- Run: `npm run lint`, `npm run test`, and `npm run build` (from `frontend/`)
