# service

## Overview
Implements core business logic for user management, JWT authentication, AES-256-GCM credential encryption, account lifecycle orchestration, chat synchronization, outbound/inbound messaging, file attachment storage, and STOMP real-time event broadcasting.

## Interface
- `[AuthService.java:AuthService]` - User registration and credential login (`register`, `login`)
- `[UserService.java:UserService]` - User listing and creation (`findAll`, `create`)
- `[CryptoService.java:CryptoService]` - AES-256-GCM encryption/decryption with AAD binding (`encrypt`, `decrypt`)
- `[AccountService.java:AccountService]` - Unified connected account management via `ConnectorRegistry` (`listUserAccounts`, `connectAccount`, `submitAuthStep`, `deleteAccount`, `aadContext`)
- `[ChatService.java:ChatService]` - Chat listing (with batch `lastMessagePreview` enrichment via `MessageRepository.findLatestPreviewsByChatIds`), ownership checks, read-state updates (`markChatAsRead`), and provider chat/message sync (`listChats`, `getChat`, `syncAccountChats`, `getOwnedChat`), with internal placeholder title healing and background backfill helpers
- `[HistorySyncService.java:HistorySyncService]` - Single-flight per-chat older-history pagination (`loadOlderHistory`) coordinating provider `HistoryLoader` calls outside DB transactions and persisting batches via `IngestionService`
- `[MessageService.java:MessageService]` - Message listing, sending, forwarding, editing, deleting, and global search (`getChatMessages`, `sendMessage`, `forwardMessage`, `editMessage`, `deleteMessage`, `search`)
- `[IngestionService.java:IngestionService]` - Centralized `ConnectorEventSink` ingestion pipeline (`ingestMessage`, `ingestHistoryBatch`, `ingestHistoryPerMessageFallback`, `onAccountRateLimited`, `onMessageEdited`, `onMessageDeleted`, `onChatReadStateUpdated`) persisting messages and `ExternalAttachmentDto`s outside DB transactions via `FileService.storeLocalAttachment`
- `[JpaActiveAccountProvider.java:JpaActiveAccountProvider]` - `ActiveAccountProvider` implementation bridging `ConnectedAccountRepository` to `ConnectorStartupListener` without exposing `repo` to `connector`
- `[FileService.java:FileService]` - Attachment upload, local ingestion, avatar storage, and authorized download (`upload`, `uploadWithTarget`, `deleteUploadedAttachment`, `storeLocalAttachment`, `saveAvatarBytes`, `copyAvatarFile`, `loadAvatarResource`, `loadOwnedFile`, `deleteFilesQuietly`, records `DownloadFile`, `UploadedAttachment`)
- `[RealtimeEventService.java:RealtimeEventService]` - Sends STOMP user-queue notifications (`notifyNewMessage`, `notifyMessageEdited`, `notifyMessageDeleted`, `notifyChatReadState`, `notifyAccountStatus`, `notifyAccountRateLimited`, `notifyAccountSelfPresence`, `notifyPresence`)
- `[SelfPresenceService.java:SelfPresenceService]` - Coordinates browser tab activity (`ACTIVE`/`IDLE`/`OFFLINE`), STOMP session disconnect grace period (25s), and provider self-presence updates (`updateAccountPresence`, `reportBrowserActivity`) respecting parallel native clients (Telegram vs Mattermost `manual` flag)

## Invariants
- `[CryptoService.java:CryptoService]` - `app.encryption.key` must Base64-decode to 32 bytes; payloads use `v1:` prefix with 12-byte IV and 128-bit GCM tag; `aadContext` binds ciphertext to `user:<userId>:<PROVIDER>`
- `[ChatService.java:ChatService.syncAccountChats]`, `[MessageService.java:MessageService.sendMessage]`, `[AccountService.java:AccountService.connectAccount]` - External network I/O runs outside DB transactions via `TransactionTemplate` so HikariCP connections are not held during provider calls
- `[FileService.java:FileService]` - Enforces 10 MB max upload size, sanitizes filenames, and verifies normalized paths stay inside `app.storage.uploads-dir`; `findOwnedMessage` and `loadOwnedFile` enforce `userId` ownership
- `[IngestionService.java:IngestionService.onMessageReceived]` - Executes asynchronously on `incomingEventExecutor` so DB transactions never block connector TDLib/WebSocket threads
- `[IngestionService.java:IngestionService.ingestMessage]`, `[IngestionService.java:IngestionService.ingestHistoryBatch]`, `[MessageService.java:MessageService.sendMessage]` - Deduplicate messages by `(chatId, externalMessageId)` and handle `DataIntegrityViolationException` races safely
- `[UserService.java:UserService.create]`, `[AccountService.java:AccountService.ensureNotConnected]` - Return `409 CONFLICT` on duplicate username/email or duplicate `(userId, provider, accountIdentifier)`

## Side Effects
- `[AuthService.java:AuthService]`, `[AccountService.java:AccountService]`, `[ChatService.java:ChatService]`, `[FileService.java:FileService]`, `[MessageService.java:MessageService]`, `[UserService.java:UserService]` - Read/write JPA repositories (`users`, `connected_accounts`, `chats`, `chat_members`, `messages`, `attachments`)
- `[AccountService.java:AccountService]` - Delegates provider connection/auth/disconnect through `ConnectorRegistry` and deletes TDLib session directories on account deletion
- `[FileService.java:FileService]` - Writes, copies, and deletes files on local disk under `app.storage.uploads-dir`
- `[RealtimeEventService.java:RealtimeEventService]` - Pushes messages to `/user/{userId}/queue/messages`, `/user/{userId}/queue/chats`, `/user/{userId}/queue/accounts`, and `/user/{userId}/queue/presence` via `SimpMessagingTemplate`

## Verification
- Run: `mvn test`
