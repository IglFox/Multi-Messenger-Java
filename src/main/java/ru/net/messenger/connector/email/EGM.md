# email

## Overview
Implements the `ProviderType.EMAIL` connector using Jakarta Mail (`IMAPS` for inbound sync and `SMTP`/`SMTPS` for outbound messages and attachments).

## Interface
- `[EmailConnector.java:EmailConnector]` - `ProviderType.EMAIL` connector implementing `MessageSender`, `MessageDeleter`, `ReadStateUpdater`, `HistoryLoader` (`providerType`, `verifyConnection`, `syncChats`, `loadHistoryBefore`, `sendMessage`, `sendAttachment`, `deleteMessage`, `markAsRead`, `EmailCredentials` record)

## Invariants
- `[EmailConnector.java:EmailConnector]` - Calls `ConnectorNetworkGuard.validateHostAndPort` before every `connectImap` and `createSmtpSession` invocation (SSRF protection)
- `[EmailConnector.java:EmailConnector]` - Strips `<script>` tags from HTML bodies via `sanitizeEmailHtml` and enforces `CONNECT_TIMEOUT_MS` on IMAP/SMTP sockets

## Side Effects
- `[EmailConnector.java:EmailConnector]` - Opens outbound IMAPS and SMTP network connections (`Store.connect`, `Transport.send`)

## Verification
- Run: `mvn test`
