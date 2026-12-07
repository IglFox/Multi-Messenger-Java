# connector

## Overview
Provides the unified `MessengerConnector` SPI, connector registry, startup session restoration, incoming message event contract, and provider implementations for Telegram (`./telegram/EGM.md`), Mattermost (REST v4 + WebSocket), and Email (IMAP/SMTP via Jakarta Mail).

## Interface
- `./telegram/EGM.md` - Telegram TDLib connector, session manager, and mapper package
- `[MessengerConnector.java:MessengerConnector]` - Provider SPI (`provider`, `useThreadRootForReply`, `initialStatus`, `requiresSessionDir`, `startSession`, `submitAuthStep`, `restoreActiveSession`, `disconnect`, `verifyConnection`, `syncChats`, `fetchMessages`, `resolveChatTitle`, `fetchMessagesBefore`, `fetchMessagesForChats`, `sendMessage`, `sendAttachment`) and records `ExternalChat`, `ExternalMessage`
- `[AbstractMessengerConnector.java:AbstractMessengerConnector]` - Base class providing AAD-bound credential decryption (`readCredentials`) and `502 Bad Gateway` error wrapping (`providerError`)
- `[ConnectorRegistry.java:ConnectorRegistry]` - Spring-injected `EnumMap` registry (`find`, `getRequired`)
- `[ConnectorStartupListener.java:ConnectorStartupListener]` - `@EventListener(ApplicationReadyEvent.class)` listener (`onApplicationReady`) restoring `AccountStatus.ACTIVE` sessions on virtual threads
- `[IncomingMessageEvent.java:IncomingMessageEvent]` - Spring application event record (`accountId`, `externalChatId`, `chatTitle`, `chatType`, `message`, `attachmentPath`, `attachmentFileName`, `attachmentMimeType`)
- `[EmailConnector.java:EmailConnector]` - `ProviderType.EMAIL` connector (`EmailCredentials` record)
- `[MattermostConnector.java:MattermostConnector]` - `ProviderType.MATTERMOST` connector (`disconnect`, `shutdown`, `MattermostCredentials` record)

## Invariants
- `[ConnectorRegistry.java:ConnectorRegistry.getRequired]` - Throws `501 NOT_IMPLEMENTED` if no `MessengerConnector` bean is registered for the requested `ProviderType`
- `[AbstractMessengerConnector.java:AbstractMessengerConnector.readCredentials]` - Requires non-blank `encryptedCredentials` and decrypts using `AccountService.aadContext(userId, provider)`
- `[EmailConnector.java:EmailConnector.validateHostAndPort]` - Enforces port range `1..65535` and blocks loopback, link-local, site-local, multicast, CGNAT (`100.64.0.0/10`), `0.0.0.0/8`, and IPv6 ULA (`fc00::/7`) addresses (SSRF protection)
- `[MattermostConnector.java:MattermostConnector]` - Uses thread `root_id` for replies (`useThreadRootForReply() == true`) and rejects replying to system posts (`type` non-blank)

## Side Effects
- `[ConnectorStartupListener.java:ConnectorStartupListener.onApplicationReady]` - Queries `ConnectedAccountRepository.findAllByStatus(AccountStatus.ACTIVE)` and spawns virtual threads to invoke `MessengerConnector.restoreActiveSession`
- `[EmailConnector.java:EmailConnector]` - Opens outbound IMAPS and SMTP network connections (`Transport.send`, `Store.connect`)
- `[MattermostConnector.java:MattermostConnector]` - Performs HTTP/WebSocket calls to Mattermost server, maintains `activeSockets` and `accountUserIds` in memory, and publishes `IncomingMessageEvent` via `ApplicationEventPublisher`

## Verification
- Run: `mvn test`
