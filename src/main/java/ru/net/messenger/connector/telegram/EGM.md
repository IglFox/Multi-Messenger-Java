# telegram

## Overview
Implements the Telegram provider connector on top of TDLib (`tdlight-java`), split into session lifecycle management, TDLib-to-aggregator mapping, and `MessengerConnector` SPI orchestration.

## Interface
- `[TelegramConnector.java:TelegramConnector]` - `ProviderType.TELEGRAM` connector implementing `MessageSender`, `MessageEditor`, `MessageDeleter`, `ReadStateUpdater`, `HistoryLoader`, `PresenceSupport`, `AvatarSupport`, `AttachmentLoader`, `SelfPresenceUpdater` (`providerType`, `initialStatus`, `prepareSessionPath`, `isPlaceholderTitle`, `startSession`, `submitAuthStep`, `restoreActiveSession`, `disconnect`, `syncChats`, `loadHistoryBefore`, `resolveChatTitle`, `sendMessage`, `sendAttachment`, `editMessage`, `deleteMessage`, `markAsRead`, `syncAvatars`, `downloadAttachment`, `updateSelfPresence`, `startBackgroundAvatarSync` with `PendingAvatar`, `avatarSyncInProgress`)
- `[TelegramRateLimitGuard.java:TelegramRateLimitGuard]` - Manages per-account `FLOOD_WAIT`/HTTP 429 cooldowns (`recordRateLimit`, `getActiveRateLimit`, `isRateLimitError`, `acquireDownloadPermit`) using a `ReentrantLock` and DB `rate_limit_until` persistence via `ConnectorEventSink`
- `[TelegramSessionManager.java:TelegramSessionManager]` - TDLib client lifecycle, 2FA login (`startLogin`, `getOrRestoreClient`, `getActiveClient`, `submitCode`, `submitPassword`, `disconnect`, `shutdown`, `useTestDc`, `ReentrantLock factoryLock` in `getFactory()`), and live update handlers (`UpdateNewMessage`, `UpdateMessageContent`, `UpdateDeleteMessages`, `UpdateChatReadInbox`, `UpdateChatReadOutbox`, `UpdateUserStatus`, `UpdateChatTitle`)
- `[TelegramMapper.java:TelegramMapper]` - TDLib-to-DTO mapping with 5-minute TTL caches (`cacheChatMeta`, `invalidateChatMeta`, `invalidateUser`, `resolveChatMeta`, `extractSenderExternalId`, `resolveSenderName`, `copyCachedAvatar`, `downloadAvatar`, `mapUserStatus`, `extractTdContent`, `toExternalMessage` overloads with optional `List<ExternalAttachmentDto>` and inline reply ID extraction) and records `ChatMeta`, `PresenceInfo`, `ExtractedTdContent`

## Invariants
- `[TelegramSessionManager.java:TelegramSessionManager]` - Requires `app.telegram.api-id > 0` and non-blank `app.telegram.api-hash`; `submitCode`/`submitPassword` require a pending `CompletableFuture` in `pendingCodes`/`pendingPasswords`
- `[TelegramConnector.java:TelegramConnector.submitAuthStep]` - Only accepts `"code"` or `"password"` steps; throws `400 BAD_REQUEST` otherwise
- `[TelegramConnector.java:TelegramConnector.restoreActiveSession]` - Only restores clients when `account.getSessionPath()` is non-blank
- `[TelegramConnector.java:TelegramConnector]` - Tracks self-sent attachment IDs in `selfSentAttachmentIds` to avoid duplicate incoming attachment ingestion

## Side Effects
- `[TelegramSessionManager.java:TelegramSessionManager]` - Loads TDLib native library (`Init.init()` guarded by `ReentrantLock factoryLock` to avoid virtual-thread pinning), reads/writes TDLib session directories under `app.telegram.sessions-dir`, maintains `activeClients`/`readyFutures`/`pendingCodes`/`pendingPasswords`, and publishes `ConnectorEvent`s via `ConnectorEventSink`
- `[TelegramConnector.java:TelegramConnector]` - Emits `ConnectorEvent`s (`MessageUpsertedEvent`, `MessageEditedEvent`, `MessageDeletedEvent`, `ChatReadStateUpdatedEvent`, `AccountRateLimitedEvent`) via `ConnectorEventSink` and spawns virtual threads for throttled incoming attachment downloads and 500ms-paced background avatar sync (`AVATAR_DOWNLOAD_DELAY_MS = 500L`)

## Verification
- Run: `mvn test`
