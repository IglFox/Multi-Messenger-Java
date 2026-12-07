# telegram

## Overview
Implements the Telegram provider connector on top of TDLib (`tdlight-java`), split into session lifecycle management, TDLib-to-aggregator mapping, and `MessengerConnector` SPI orchestration.

## Interface
- `[TelegramConnector.java:TelegramConnector]` - `ProviderType.TELEGRAM` connector (`initialStatus`, `requiresSessionDir`, `startSession`, `submitAuthStep`, `restoreActiveSession`, `disconnect`, `syncChats`, `fetchMessages`, `fetchMessagesBefore`, `resolveChatTitle`, `sendMessage`, `sendAttachment`)
- `[TelegramSessionManager.java:TelegramSessionManager]` - TDLib client lifecycle, 2FA login (`startLogin`, `getOrRestoreClient`, `getActiveClient`, `submitCode`, `submitPassword`, `disconnect`, `shutdown`), and account status updates
- `[TelegramMapper.java:TelegramMapper]` - TDLib-to-DTO mapping with 5-min TTL caches (`cacheChatMeta`, `invalidateChatMeta`, `invalidateUser`, `resolveChatMeta`, `extractSenderExternalId`, `resolveSenderName`, `downloadAvatar`, `mapUserStatus`, `extractReplyIds`, `extractContent`, `toExternalMessage`, `downloadFile`) and records `ChatMeta`, `PresenceInfo`, `ExtractedTdContent`

## Invariants
- `[TelegramSessionManager.java:TelegramSessionManager]` - Requires `app.telegram.api-id > 0` and non-blank `app.telegram.api-hash`; `submitCode`/`submitPassword` require a pending `CompletableFuture` in `pendingCodes`/`pendingPasswords`
- `[TelegramConnector.java:TelegramConnector.submitAuthStep]` - Only accepts `"code"` or `"password"` steps; throws `400 BAD_REQUEST` otherwise
- `[TelegramConnector.java:TelegramConnector.restoreActiveSession]` - Only restores clients when `account.getSessionPath()` is non-blank
- `[TelegramConnector.java:TelegramConnector]` - Tracks self-sent attachment IDs in `selfSentAttachmentIds` to avoid duplicate incoming attachment ingestion

## Side Effects
- `[TelegramSessionManager.java:TelegramSessionManager]` - Loads TDLib native library (`Init.init()`), reads/writes TDLib session directories under `app.telegram.sessions-dir`, maintains `activeClients`/`readyFutures`/`pendingCodes`/`pendingPasswords`, updates `ConnectedAccount.status` in DB, and emits WebSocket notifications via `RealtimeEventService`
- `[TelegramConnector.java:TelegramConnector]` - Publishes `IncomingMessageEvent` via `ApplicationEventPublisher` and spawns virtual threads to download incoming attachments

## Verification
- Run: `mvn test`
