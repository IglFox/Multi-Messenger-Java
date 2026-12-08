# connector

## Overview
Provides the unified `MessengerConnector` SPI, connector registry, SSRF network guard, startup session restoration, capability contracts (`./capability/EGM.md`), event stream (`./event/EGM.md`), immutable models (`./model/EGM.md`), and provider implementations in `./telegram/EGM.md`, `./mattermost/EGM.md`, and `./email/EGM.md`.

## Interface
- `./capability/EGM.md` - Optional capability interfaces (`MessageSender`, `HistoryLoader`, `PresenceSupport`, `AvatarSupport`, `AttachmentLoader`, `SelfPresenceUpdater`) and `ConnectorCapability` enum
- `./event/EGM.md` - Sealed `ConnectorEvent` stream and non-blocking `ConnectorEventSink`
- `./model/EGM.md` - JPA-free DTOs (`ConnectorAccountContext`, `ExternalChatDto`, `ExternalMessageDto`, `HistoryPageResult`, etc.)
- `./telegram/EGM.md` - Telegram TDLib connector, session manager, and mapper package
- `./mattermost/EGM.md` - Mattermost REST v4 + WebSocket connector package
- `./email/EGM.md` - Email IMAPS/SMTP connector package
- `[MessengerConnector.java:MessengerConnector]` - Provider SPI (`provider`, `useThreadRootForReply`, `initialStatus`, `requiresSessionDir`, `startSession`, `submitAuthStep`, `restoreActiveSession`, `disconnect`, `verifyConnection`, `syncChats`, `fetchMessages`, `resolveChatTitle`, `fetchMessagesBefore`, `fetchLocalMessagesForChats`, `fetchMessagesForChats`, `sendMessage`, `sendAttachment`) and records `ExternalChat` (includes `avatarPath`, `presenceStatus`, `lastSeenAt`), `ExternalMessage` (includes `senderAvatarPath`)
- `[AbstractMessengerConnector.java:AbstractMessengerConnector]` - Base class providing AAD-bound credential decryption (`readCredentials`) and `502 Bad Gateway` error wrapping (`providerError`)
- `[ConnectorRegistry.java:ConnectorRegistry]` - Spring-injected `EnumMap` registry (`find`, `getRequired`, `getMessageSender`, `getHistoryLoader`, `getCapabilities`)
- `[ConnectorNetworkGuard.java:ConnectorNetworkGuard]` - Shared SSRF guard (`validateHttpUrl`, `validateHostAndPort`)
- `[ConnectorStartupListener.java:ConnectorStartupListener]` - `@EventListener(ApplicationReadyEvent.class)` listener (`onApplicationReady`) restoring `AccountStatus.ACTIVE` sessions with bounded concurrency (`Semaphore`)
- `[IncomingMessageEvent.java:IncomingMessageEvent]` - Spring application event record (`accountId`, `externalChatId`, `chatTitle`, `chatType`, `message`, `attachmentPath`, `attachmentFileName`, `attachmentMimeType`)

## Invariants
- `[ConnectorRegistry.java:ConnectorRegistry.getRequired]` - Throws `501 NOT_IMPLEMENTED` if no `MessengerConnector` bean is registered for the requested `ProviderType`
- `[AbstractMessengerConnector.java:AbstractMessengerConnector.readCredentials]` - Requires non-blank `encryptedCredentials` and decrypts using `AccountService.aadContext(userId, provider)`
- `[ConnectorNetworkGuard.java:ConnectorNetworkGuard.validateHostAndPort]` - Enforces port range `1..65535` and unconditionally blocks `anyLocal` (`0.0.0.0`), `linkLocal`, and `multicast` addresses; also blocks `loopback`, `siteLocal`, CGNAT (`100.64.0.0/10`), `0.0.0.0/8`, and IPv6 ULA (`fc00::/7`) addresses unless `app.security.allow-private-hosts=true` (enabled in `application-dev.yml`)

## Side Effects
- `[ConnectorStartupListener.java:ConnectorStartupListener.onApplicationReady]` - Queries `ConnectedAccountRepository.findAllByStatus(AccountStatus.ACTIVE)` and spawns virtual threads (capped by `Semaphore`) to invoke `MessengerConnector.restoreActiveSession`

## Verification
- Run: `mvn test`
