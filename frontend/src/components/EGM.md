# UI Feature Components (`components`)

## Overview
Domain-specific React components implementing authentication, chat navigation, message feeds, threaded replies, message composition, attachment downloads, message forwarding, and messenger account management. Built on top of `./ui/EGM.md`, `../api.js`, and `../lib/utils.js`.

## Interface
- `[AccountsModal.jsx:AccountsModal]` — Modal dialog for listing, syncing, deleting, and connecting Telegram (phone + code + 2FA), Mattermost (URL + PAT), and Email (IMAP/SMTP + app password) accounts.
- `[AttachmentList.jsx:AttachmentList]`, `[AttachmentList.jsx:formatFileSize]` — Renders downloadable attachment chips with size formatting and loading/error states.
- `[AuthView.jsx:AuthView]` — Login and registration view with tab switching and credential submission.
- `[ErrorBoundary.jsx:ErrorBoundary]` — React error boundary class component catching render errors and offering page reload recovery.
- `[ChatSidebar.jsx:ChatSidebar]` — Left navigation sidebar with local chat title filtering, provider filter tabs (`ALL`, `TELEGRAM`, `MATTERMOST`, `EMAIL`), collapsible `Channels` and `Direct Messages` sections, and account modal trigger.
- `[ForwardModal.jsx:ForwardModal]` — Modal dialog to search and select a target chat across any provider for forwarding a message.
- `[MessageComposer.jsx:MessageComposer]` — Message input form supporting Enter-to-send, Shift+Enter newline, reply preview bar, optional email subject field, and multi-file attachment staging.
- `[MessageList.jsx:MessageList]`, `[MessageList.jsx:resolveSenderName]`, `[MessageList.jsx:pluralizeReplies]` — Main message timeline with day dividers, 5-minute sender grouping, hover action bar (reply, thread, forward), sandboxed HTML/plain-text email rendering with expand/collapse, attachment lists, and thread reply counters.
- `[ThreadPanel.jsx:ThreadPanel]` — Right-side drawer displaying a thread's root message, filtered replies, and a compact `[MessageComposer.jsx:MessageComposer]` for thread replies.
- `[TopBar.jsx:TopBar]` — Top application bar with brand header, global message search + results popover, WebSocket status indicator, theme toggle, accounts button, and user dropdown menu.
- Subdirectories: `./ui/EGM.md` — Reusable Radix/Tailwind UI primitives.

## Invariants
- `[MessageList.jsx:MessageList]` hides thread replies (`m.threadRootExternalId && rootExtIds.has(m.threadRootExternalId)`) from the main feed and aggregates their count onto the root message; `[ThreadPanel.jsx:ThreadPanel]` matches replies where `m.id !== rootMessage.id && (m.threadRootExternalId === rootExtId || m.replyToExternalId === rootExtId)`.
- `[MessageList.jsx:MessageList]` renders HTML emails inside a sandboxed `<iframe>` (`sandbox="allow-same-origin allow-popups allow-popups-to-escape-sandbox"`) with `<base target="_blank" />` and caps initial height at `420px` unless expanded.
- `[MessageList.jsx:resolveSenderName]` never merges consecutive incoming messages in non-`PRIVATE` chats when either message has a fallback/numeric sender name (`isFallbackSender`).
- `[MessageComposer.jsx:MessageComposer]` disables submission when `!value.trim() || isSending`, even if files are attached.
- `[AttachmentList.jsx:AttachmentList]` delegates `401` download errors to `onAuthError` when provided.

## Side Effects
- `[AuthView.jsx:AuthView]` calls `api.register` / `api.login` and persists JWT/user info via `saveAuth` (`localStorage`).
- `[AccountsModal.jsx:AccountsModal]` mutates backend account state via `api.syncAccount`, `api.deleteAccount`, `api.startTelegram`, `api.submitTelegramCode`, `api.submitTelegramPassword`, `api.connectMattermost`, `api.connectEmail`, then invokes `onChanged()`.
- `[AttachmentList.jsx:AttachmentList]` triggers authenticated file downloads via `api.downloadFile`.
- `[MessageList.jsx:MessageList]` and `[ThreadPanel.jsx:ThreadPanel]` scroll the message viewport via `scrollIntoView({ behavior: 'smooth' })`.

## Verification
- Run: `npm run build` (from `frontend/`)
