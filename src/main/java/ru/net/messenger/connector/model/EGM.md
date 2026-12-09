# model

## Overview
Defines immutable, JPA-free data transfer records and enums exchanged between the service layer and `MessengerConnector` implementations.

## Interface
- `[ConnectorAccountContext.java:ConnectorAccountContext]` - Snapshot of connected account credentials, session path, and rate-limit state (`accountId`, `userId`, `provider`, `accountIdentifier`, `encryptedCredentials`, `sessionPath`, `rateLimitUntil`)
- `[ExternalChatDto.java:ExternalChatDto]` - Provider chat metadata (`externalChatId`, `type`, `title`, `lastMessageAt`, `avatarPath`, `presenceStatus`, `lastSeenAt`, `lastReadOutboxExternalId`, `lastReadInboxExternalId`, `unreadCount`)
- `[ExternalMessageDto.java:ExternalMessageDto]` - Provider message payload with defensive-copied `attachments` list, reply/thread metadata, and `senderAvatarPath`
- `[ExternalAttachmentDto.java:ExternalAttachmentDto]` - Temporary local attachment file reference (`tempFilePath`, `fileName`, `mimeType`)
- `[LoadHistoryCommand.java:LoadHistoryCommand]` - Paginated history request (`externalChatId`, `cursor`, `limit`)
- `[HistoryPageResult.java:HistoryPageResult]` - Paginated history response (`Status`: `SUCCESS` | `RATE_LIMITED`, `messages`, `nextCursor`, `fullySynced`, `rateLimitUntil`)
- `[IngestionSource.java:IngestionSource]` - Origin tag (`REALTIME`, `HISTORY_BACKFILL`, `SYNC`)

## Invariants
- All records in `connector.model` are immutable and independent of `jakarta.persistence` / `domain` entities.
- `ExternalMessageDto` and `HistoryPageResult` defensively copy collection fields to unmodifiable lists.

## Side Effects
- None (pure data structures).

## Verification
- Run: `mvn test`
