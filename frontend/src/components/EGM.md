# UI Feature Components (`components`)

## Overview
Domain-specific React components implementing authentication, chat navigation, message feeds, threaded replies, message composition, attachment downloads, message forwarding, and messenger account management. Built on top of `./ui/EGM.md`, `../api.js`, and `../lib/utils.js`.

## Interface
- `[AccountRail.jsx:AccountRail]` — Left vertical rail for filtering chats by connected account (`selectedAccountId`), displaying per-account `selfPresence` indicators with dropdown status controls (`onChangePresence`), or opening `AccountsModal`.
- `[AccountsModal.jsx:AccountsModal]` — Modal dialog for listing, syncing, deleting, and connecting Telegram (phone + code + 2FA), Mattermost (URL + PAT), and Email (IMAP/SMTP + app password) accounts.
- `[AttachmentList.jsx:AttachmentList]`, `[AttachmentList.jsx:formatFileSize]` — Renders image attachments as lazy-loaded (`IntersectionObserver`) inline previews with a Lightbox `Dialog`, audio/voice attachments via `[VoicePlayer.jsx:VoicePlayer]`, and other files as downloadable chips with size formatting and loading/error states.
- `[AuthView.jsx:AuthView]` — Login and registration view with tab switching and credential submission.
- `[ErrorBoundary.jsx:ErrorBoundary]` — React error boundary class component catching render errors and offering page reload recovery.
- `[ChatSidebar.jsx:ChatSidebar]` — Left navigation sidebar with local chat title filtering, global message search (`onSearchSubmit`, `searchResults`, `onSelectSearchResult`, `onClearSearch`), segmented filter tabs (`PRIVATE` "Чаты", `UNREAD` "Непрочитанные", `GROUPS` "Группы") over a flat `ChatCard` list displaying `lastMessagePreview` (with `CHAT_TYPE_SUBTITLE` fallback), and a bottom `"Новый чат"` stub button (`stubNotice`).
- `[ForwardModal.jsx:ForwardModal]` — Modal dialog to search and select a target chat across any provider for forwarding a message.
- `[MessageComposer.jsx:MessageComposer]` — Message input form supporting Enter-to-send, Shift+Enter newline, focus retention across sends (`readOnly={isSending}` + `textareaRef`) and reply selection, reply preview bar, optional email subject field, and multi-file attachment staging.
- `[MessageList.jsx:MessageList]`, `[MessageList.jsx:resolveSenderName]`, `[MessageList.jsx:pluralizeReplies]` — Main message timeline with history pagination (`hasMore`, `isLoadingMore`, `onLoadMore` rendering "Загрузить более ранние"), day dividers, 5-minute sender grouping, `PRIVATE`-chat avatar fallback (`msg.senderAvatarUrl || chatAvatarUrl`), side-aligned hover action bar (reply, thread, forward, inline edit, delete with self/everyone confirmation), `editedAt`/`deletedAt` rendering, `Check`/`CheckCheck` outgoing read receipts, sandboxed HTML/plain-text email rendering with expand/collapse, attachment lists, and thread reply counters.
- `[ProviderIcon.jsx:ProviderIcon]` — SVG icon component for `TELEGRAM`, `MATTERMOST`, and `EMAIL` providers.
- `[ThreadPanel.jsx:ThreadPanel]` — Right-side dual-tab Inspector (`activeTab`: `'THREAD' | 'PROFILE'`, `onTabChange`) displaying either a thread's root message, filtered replies, and a compact `[MessageComposer.jsx:MessageComposer]`, or chat/user profile details with an avatar zoom `Dialog`.
- `[TopBar.jsx:TopBar]` — Top application bar with brand header, WebSocket status indicator, theme toggle, and user dropdown menu (including an accounts modal `DropdownMenuItem`).
- `[VoicePlayer.jsx:VoicePlayer]` — Compact inline audio/voice player with lazy JWT-authenticated loading, seekable progress bar, `1×`/`1.5×`/`2×` playback speed toggle, download button, and single-active-playback coordination.
- Subdirectories: `./ui/EGM.md` — Reusable Radix/Tailwind UI primitives.

## Invariants
- `[MessageList.jsx:MessageList]` hides thread replies (`m.threadRootExternalId && rootExtIds.has(m.threadRootExternalId)`) from the main feed and aggregates their count onto the root message; `[ThreadPanel.jsx:ThreadPanel]` matches replies where `m.id !== rootMessage.id && (m.threadRootExternalId === rootExtId || m.replyToExternalId === rootExtId)`.
- `[MessageList.jsx:MessageList]` renders HTML emails inside a sandboxed `<iframe>` (`sandbox="allow-same-origin allow-popups allow-popups-to-escape-sandbox"`) with `<base target="_blank" />` and caps initial height at `420px` unless expanded.
- `[MessageList.jsx:resolveSenderName]` never merges consecutive incoming messages in non-`PRIVATE` chats when either message has a fallback/numeric sender name (`isFallbackSender`).
- `[MessageComposer.jsx:MessageComposer]` disables submission when `!value.trim() || isSending`, even if files are attached.
- `[AttachmentList.jsx:AttachmentList]` and `[VoicePlayer.jsx:VoicePlayer]` delegate `401` media/download errors to `onAuthError` when provided; `[VoicePlayer.jsx:VoicePlayer]` ensures at most one voice attachment plays at a time across the page.

## Side Effects
- `[AuthView.jsx:AuthView]` calls `api.register` / `api.login` and persists JWT/user info via `saveAuth` (`localStorage`).
- `[AccountsModal.jsx:AccountsModal]` mutates backend account state via `api.syncAccount`, `api.deleteAccount`, `api.startTelegram`, `api.submitTelegramCode`, `api.submitTelegramPassword`, `api.connectMattermost`, `api.connectEmail`, then invokes `onChanged()`.
- `[AttachmentList.jsx:AttachmentList]` triggers authenticated file downloads via `api.downloadFile` and loads inline image previews via `fetchMediaObjectUrl`; `[VoicePlayer.jsx:VoicePlayer]` loads audio blobs on demand via `fetchMediaObjectUrl` and manages `<audio>` playback.
- `[MessageList.jsx:MessageList]` and `[ThreadPanel.jsx:ThreadPanel]` scroll the message viewport via `scrollIntoView({ behavior: 'smooth' })`.

## Verification
- Run: `npm run build`, `npm run test`, and `npm run lint` (from `frontend/`)
