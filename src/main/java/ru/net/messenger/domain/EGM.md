# domain

## Overview
Defines JPA entity models representing users, connected messenger accounts, chats, chat members, messages, and file attachments.

## Interface
- `[User.java:User]` - JPA entity mapped to `users` (`id`, `username`, `email`, `passwordHash`, `createdAt`)
- `[ConnectedAccount.java:ConnectedAccount]` - JPA entity mapped to `connected_accounts` (`user`, `provider`, `accountIdentifier`, `encryptedCredentials`, `sessionPath`, `status`, `rateLimitUntil`, `rateLimitReason`, `presenceMode`, `selfPresence`, `createdAt`)
- `[Chat.java:Chat]` - JPA entity mapped to `chats` (`connectedAccount`, `externalChatId`, `type`, `title`, `avatarPath`, `presenceStatus`, `lastSeenAt`, `lastMessageAt`, `historySyncCursor`, `historyFullySynced`, `lastSyncedAt`, `lastReadOutboxExternalId`, `lastReadInboxExternalId`, `unreadCount`)
- `[ChatMember.java:ChatMember]` - JPA entity mapped to `chat_members` (`chat`, `externalUserId`, `displayName`, `contactHandle`, `avatarPath`)
- `[Message.java:Message]` - JPA entity mapped to `messages` (`chat`, `senderMember`, `externalMessageId`, `replyToExternalId`, `threadRootExternalId`, `replyPreview`, `subject`, `body`, `direction`, `sentAt`, `editedAt`, `deletedAt`)
- `[Attachment.java:Attachment]` - JPA entity mapped to `attachments` (`message`, `fileName`, `mimeType`, `fileSize`, `storagePath`)
- `./enums/EGM.md` - Domain enumerations (`AccountStatus`, `ChatType`, `MessageDirection`, `PresenceMode`, `PresenceStatus`, `ProviderType`)

## Invariants
- `[User.java:User]` - `username` (max 50) and `email` (max 120) must be unique and non-null; `createdAt` is non-updatable
- `[ConnectedAccount.java:ConnectedAccount]` - `status` defaults to `AccountStatus.PENDING` and `createdAt` is non-updatable; `user` and `provider` are non-null
- `[Message.java:Message]` - `sentAt` defaults to `Instant.now()` when constructed with `null`; `chat` and `direction` are non-null
- `[Attachment.java:Attachment]`, `[Chat.java:Chat]`, `[ChatMember.java:ChatMember]` - Required `ManyToOne` parent associations use `FetchType.LAZY`

## Side Effects
- None

## Verification
- Run: `mvn test`
