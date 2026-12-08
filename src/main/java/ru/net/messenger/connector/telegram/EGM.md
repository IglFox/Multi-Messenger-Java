# telegram

## Overview
Implements the Telegram provider connector on top of TDLib (`tdlight-java`), split into session lifecycle management, TDLib-to-aggregator mapping, and `MessengerConnector` SPI orchestration.

## Interface
- `[TelegramConnector.java:TelegramConnector]` - `ProviderType.TELEGRAM` connector (`provider`, `initialStatus`, `requiresSessionDir`, `startSession`, `submitAuthStep`, `restoreActiveSession`, `disconnect`, `syncChats`, `fetchMessages`, `fetchMessagesBefore`, `fetchLocalMessagesForChats`, `fetchMessagesForChats`, `resolveChatTitle`, `sendMessage`, `sendAttachment`, `startBackgroundAvatarSync` with `PendingAvatar`, `avatarSyncInProgress`, `downloadSemaphore` (`MAX_CONCURRENT_DOWNLOADS = 2`), `downloadCooldownUntil`, `historyCooldownUntil`, `sessionDirsByAccount`, `recordFloodWait`/`isCooldownActive`, and 10m `avatarSyncCooldownUntil`)
- `[TelegramSessionManager.java:TelegramSessionManager]` - TDLib client lifecycle, 2FA login (`startLogin`, `getOrRestoreClient`, `getActiveClient`, `submitCode`, `submitPassword`, `disconnect`, `shutdown`, `useTestDc`, `ReentrantLock factoryLock` in `getFactory()`), and live update handlers (`UpdateUserStatus` / `handleUserStatusUpdate`, `UpdateChatTitle` / `handleChatTitleUpdate`)
- `[TelegramMapper.java:TelegramMapper]` - TDLib-to-DTO mapping with 6-hour TTL caches (`cacheChatMeta`, `invalidateChatMeta`, `invalidateUser`, `resolveChatMeta`, `extractSenderExternalId`, `resolveSenderName`, `copyCachedAvatar`, `downloadAvatar` with `isFloodWait`/`isTimeout` circuit-breaker, `extractFloodWaitSeconds`, `mapUserStatus`, `extractTdContent`, `toExternalMessage` including inline reply ID extraction) and records `ChatMeta`, `PresenceInfo`, `ExtractedTdContent`

## Invariants
- `[TelegramSessionManager.java:TelegramSessionManager]` - Requires `app.telegram.api-id > 0` and non-blank `app.telegram.api-hash`; `submitCode`/`submitPassword` require a pending `CompletableFuture` in `pendingCodes`/`pendingPasswords`
- `[TelegramConnector.java:TelegramConnector.submitAuthStep]` - Only accepts `"code"` or `"password"` steps; throws `400 BAD_REQUEST` otherwise
- `[TelegramConnector.java:TelegramConnector.restoreActiveSession]` - Only restores clients when `account.getSessionPath()` is non-blank
- `[TelegramConnector.java:TelegramConnector]` - Tracks self-sent attachment IDs in `selfSentAttachmentIds` to avoid duplicate incoming attachment ingestion

## Side Effects
- `[TelegramSessionManager.java:TelegramSessionManager]` - Loads TDLib native library (`Init.init()` guarded by `ReentrantLock factoryLock` to avoid virtual-thread pinning), reads/writes TDLib session directories under `app.telegram.sessions-dir`, maintains `activeClients`/`readyFutures`/`pendingCodes`/`pendingPasswords`, updates `ConnectedAccount.status`, `Chat.presenceStatus`/`lastSeenAt`, and `Chat.title` in DB, and emits WebSocket notifications via `RealtimeEventService` (`/user/queue/accounts`, `/user/queue/presence`)
- `[TelegramConnector.java:TelegramConnector]` - Publishes `IncomingMessageEvent` via `ApplicationEventPublisher`, persists `flood_wait_until.txt` in the session directory on `FLOOD_WAIT`, and spawns virtual threads for 350ms-throttled incoming attachment downloads (`downloadAttachmentThrottled`) and 500ms-paced background avatar sync (`AVATAR_DOWNLOAD_DELAY_MS = 500L`, enforcing a 10m cooldown in `avatarSyncCooldownUntil` on `FLOOD_WAIT`/timeout)

## Verification
- Run: `mvn test`
