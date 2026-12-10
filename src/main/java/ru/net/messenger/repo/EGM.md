# repo

## Overview
Provides Spring Data JPA repositories for persisting and querying users, connected accounts, chats, chat members, messages, and attachments.

## Interface
- `[UserRepository.java:UserRepository]` - `JpaRepository<User, Long>` (`existsByUsernameOrEmail`, `findByUsername`, `findByUsernameOrEmail`)
- `[ConnectedAccountRepository.java:ConnectedAccountRepository]` - `JpaRepository<ConnectedAccount, Long>` (`findAllByUserIdOrderByCreatedAtDesc`, `findByIdAndUserId`, `existsByUserIdAndProviderAndAccountIdentifier`, `findAllByStatus`, `updateRateLimit`)
- `[ChatRepository.java:ChatRepository]` - `JpaRepository<Chat, Long>` (`findAllByUserIdWithAccount`, `findAllByConnectedAccountId`, `findByConnectedAccountIdAndExternalChatId`, `findByIdAndConnectedAccountUserId`, `incrementUnreadCount`, `updateSyncState`, `upsertChat`)
- `[ChatMemberRepository.java:ChatMemberRepository]` - `JpaRepository<ChatMember, Long>` (`findByChatIdAndExternalUserId`, `findByIdAndChatConnectedAccountUserId`)
- `[MessageRepository.java:MessageRepository]` - `JpaRepository<Message, Long>` (`findRecentByChatId`, `findRecentByChatIdBefore`, `searchByUserId`, `findByChatIdAndExternalMessageId`, `findAllByChatIdAndExternalMessageIdIn`, `findOwnedById`, `existsThreadReplies`, `findLatestPreviewsByChatIds`, `LatestMessageProjection`)
- `[AttachmentRepository.java:AttachmentRepository]` - `JpaRepository<Attachment, Long>` (`findAllByMessageIdIn`, `findStoragePathsByAccountId`)

## Invariants
- `[ChatRepository.java:ChatRepository.findAllByUserIdWithAccount]`, `[MessageRepository.java:MessageRepository.findRecentByChatId]`, `[MessageRepository.java:MessageRepository.findRecentByChatIdBefore]`, `[MessageRepository.java:MessageRepository.searchByUserId]` - Use `JOIN FETCH` / `LEFT JOIN FETCH` to eagerly load `connectedAccount`, `chat`, and `senderMember` in a single query and avoid N+1 lazy loading
- `[MessageRepository.java:MessageRepository.findLatestPreviewsByChatIds]` - Uses PostgreSQL `DISTINCT ON (m.chat_id)` to fetch the latest message preview per chat in a single batch query
- `[ChatRepository.java:ChatRepository.incrementUnreadCount]` - Uses PostgreSQL `UPDATE ... RETURNING unread_count` without clearing the `EntityManager` so loaded entities stay attached in the same transaction
- `[ChatRepository.java:ChatRepository.updateSyncState]`, `[ChatRepository.java:ChatRepository.upsertChat]`, `[ConnectedAccountRepository.java:ConnectedAccountRepository.updateRateLimit]` - Use `@Modifying(flushAutomatically = true)` without `clearAutomatically = true` to avoid detaching entities mid-transaction
- `[ChatRepository.java:ChatRepository.findByIdAndConnectedAccountUserId]`, `[ChatMemberRepository.java:ChatMemberRepository.findByIdAndChatConnectedAccountUserId]`, `[ConnectedAccountRepository.java:ConnectedAccountRepository.findByIdAndUserId]`, `[MessageRepository.java:MessageRepository.searchByUserId]` - Scope lookups by `userId` to enforce tenant ownership

## Side Effects
- `[UserRepository.java:UserRepository]`, `[ConnectedAccountRepository.java:ConnectedAccountRepository]`, `[ChatRepository.java:ChatRepository]`, `[ChatMemberRepository.java:ChatMemberRepository]`, `[MessageRepository.java:MessageRepository]`, `[AttachmentRepository.java:AttachmentRepository]` - Execute SQL reads/writes against the configured relational database

## Verification
- Run: `mvn test`
