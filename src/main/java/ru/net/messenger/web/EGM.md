# web

## Overview
Exposes REST API controllers for health checks, authentication, user management, connected messenger accounts, chats, messages, and file attachments.

## Interface
- `[HealthController.java:HealthController]` - `GET /api/health` server health check
- `[AuthController.java:AuthController]` - `/api/auth` (`POST /register`, `POST /login`, `GET /me`)
- `[UserController.java:UserController]` - `/api/users` (`GET`, `POST`)
- `[AccountController.java:AccountController]` - `/api/accounts` (`GET`, `POST /{provider}/connect`, `POST /{id}/auth-step`, `POST /{id}/sync`, `POST /presence`, `@MessageMapping("/presence")`, `PUT /{id}/presence`, `DELETE /{id}`)
- `[ChatController.java:ChatController]` - `/api/chats` (`GET` with optional `provider`/`accountId` filters, `GET /{id}`, `GET /{id}/avatar`, `POST /{id}/history/load`, `POST /{id}/read`)
- `[MessageController.java:MessageController]` - `/api` (`GET /chats/{chatId}/messages` with `before`/`limit`, `POST /chats/{chatId}/messages`, `PATCH /messages/{id}`, `DELETE /messages/{id}`, `POST /messages/{id}/forward`, `GET /messages/search`)
- `[FileController.java:FileController]` - `/api/files` (`POST` multipart upload, `GET /{id}` download, `GET /members/{id}/avatar`)

## Invariants
- `[AuthController.java:AuthController]`, `[AccountController.java:AccountController]`, `[ChatController.java:ChatController]`, `[MessageController.java:MessageController]`, `[FileController.java:FileController]` - Authenticated endpoints extract `Long userId` via `@AuthenticationPrincipal` populated by `JwtAuthFilter`
- `[FileController.java:FileController.download]` - Sets `Content-Disposition: attachment`, `X-Content-Type-Options: nosniff`, and `MediaType.APPLICATION_OCTET_STREAM` on file downloads
- `[AuthController.java:AuthController]`, `[MessageController.java:MessageController]`, `[UserController.java:UserController]` - Request bodies are validated via `@Valid`

## Side Effects
- `[FileController.java:FileController.upload]` - Persists uploaded file via `FileService.uploadWithTarget` and dispatches `sendAttachment` through `ConnectorRegistry`
- `[AccountController.java:AccountController]`, `[MessageController.java:MessageController]`, `[AuthController.java:AuthController]`, `[UserController.java:UserController]` - Delegate state-mutating operations (DB writes, external provider sync/messaging, and account deletion) to service layer

## Verification
- Run: `mvn test`
