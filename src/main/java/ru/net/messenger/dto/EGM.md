# dto

## Overview
Defines immutable Java record DTOs for REST API requests, responses, and domain-to-API projections with Jakarta Bean Validation constraints.

## Interface
- `[AuthResponse.java:AuthResponse]` - JWT authentication response (`accessToken`, `userId`, `username`)
- `[CreateUserRequest.java:CreateUserRequest]` - User registration request (`username`, `email`, `password`)
- `[LoginRequest.java:LoginRequest]` - Login request (`login`, `password`)
- `[UserDto.java:UserDto]` - Public user projection (`from(User)`)
- `[AccountDto.java:AccountDto]` - Connected account projection (`from(ConnectedAccount)`, `from(ConnectedAccount, ConnectorRegistry)` including `rateLimitUntil`, `rateLimitReason`, `presenceMode`, `selfPresence`, capability flags)
- `[ChatDto.java:ChatDto]` - Chat projection (`from(Chat)`, `from(Chat, String)`, `from(Chat, String, ConnectorRegistry)` including `lastMessagePreview`, sync state, `lastReadOutboxExternalId`, `lastReadInboxExternalId`, `unreadCount`, and capability flags `supportsEdit`, `supportsDelete`, `supportsRevokeForEveryone`, `supportsOutgoingReadReceipts`)
- `[MessageDto.java:MessageDto]` - Message projection (`from(Message)`, `from(Message, ProviderType)`, `from(Message, List<AttachmentDto>)`, `from(Message, ProviderType, List<AttachmentDto>)` including `editedAt`, `deletedAt`)
- `[AttachmentDto.java:AttachmentDto]` - Attachment projection (`from(Attachment)`)
- `[SendMessageRequest.java:SendMessageRequest]` - Send message request (`body`, `subject`, `replyToMessageId`)
- `[EditMessageRequest.java:EditMessageRequest]` - Edit message request (`body`)
- `[ForwardMessageRequest.java:ForwardMessageRequest]` - Forward message request (`targetChatId`)
- `[MarkChatReadRequest.java:MarkChatReadRequest]` - Mark-chat-read request (`lastReadExternalMessageId`)
- `[HistoryLoadResponse.java:HistoryLoadResponse]` - History sync pagination response (`loadedCount`, `hasMore`, `status`, `retryAfterSeconds`)

## Invariants
- `[UserDto.java:UserDto]`, `[AccountDto.java:AccountDto]` - Never expose `User.passwordHash` or `ConnectedAccount.encryptedCredentials`
- `[AttachmentDto.java:AttachmentDto.from]` - Always formats `downloadUrl` as `"/api/files/" + attachment.getId()`
- `[ChatDto.java:ChatDto.from]` - Formats `avatarUrl` as `"/api/chats/" + chat.getId() + "/avatar"` when `chat.getAvatarPath()` is non-blank (otherwise `null`)
- `[MessageDto.java:MessageDto.from]` - Defensively copies `attachments` via `List.copyOf` (or `List.of()` when null) and formats `senderAvatarUrl` as `"/api/files/members/" + senderMember.getId() + "/avatar"` when `senderMember.getAvatarPath()` is non-blank
- `[CreateUserRequest.java:CreateUserRequest]`, `[LoginRequest.java:LoginRequest]`, `[SendMessageRequest.java:SendMessageRequest]`, `[ForwardMessageRequest.java:ForwardMessageRequest]` - Enforce Jakarta Validation constraints (`@NotBlank`, `@Email`, `@Size`, `@NotNull`)

## Side Effects
- None

## Verification
- Run: `mvn test`
