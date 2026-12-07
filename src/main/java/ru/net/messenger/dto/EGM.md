# dto

## Overview
Defines immutable Java record DTOs for REST API requests, responses, and domain-to-API projections with Jakarta Bean Validation constraints.

## Interface
- `[AuthResponse.java:AuthResponse]` - JWT authentication response (`accessToken`, `userId`, `username`)
- `[CreateUserRequest.java:CreateUserRequest]` - User registration request (`username`, `email`, `password`)
- `[LoginRequest.java:LoginRequest]` - Login request (`login`, `password`)
- `[UserDto.java:UserDto]` - Public user projection (`from(User)`)
- `[AccountDto.java:AccountDto]` - Connected account projection (`from(ConnectedAccount)`)
- `[ChatDto.java:ChatDto]` - Chat projection (`from(Chat)`)
- `[MessageDto.java:MessageDto]` - Message projection (`from(Message)`, `from(Message, List<AttachmentDto>)`)
- `[AttachmentDto.java:AttachmentDto]` - Attachment projection (`from(Attachment)`)
- `[SendMessageRequest.java:SendMessageRequest]` - Send message request (`body`, `subject`, `replyToMessageId`)
- `[ForwardMessageRequest.java:ForwardMessageRequest]` - Forward message request (`targetChatId`)

## Invariants
- `[UserDto.java:UserDto]`, `[AccountDto.java:AccountDto]` - Never expose `User.passwordHash` or `ConnectedAccount.encryptedCredentials`
- `[AttachmentDto.java:AttachmentDto.from]` - Always formats `downloadUrl` as `"/api/files/" + attachment.getId()`
- `[MessageDto.java:MessageDto.from]` - Defensively copies `attachments` via `List.copyOf` (or `List.of()` when null)
- `[CreateUserRequest.java:CreateUserRequest]`, `[LoginRequest.java:LoginRequest]`, `[SendMessageRequest.java:SendMessageRequest]`, `[ForwardMessageRequest.java:ForwardMessageRequest]` - Enforce Jakarta Validation constraints (`@NotBlank`, `@Email`, `@Size`, `@NotNull`)

## Side Effects
- None

## Verification
- Run: `mvn test`
