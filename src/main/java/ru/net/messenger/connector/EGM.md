# connector

## Overview
Provides the unified `MessengerConnector` SPI, connector registry, SSRF network guard, startup session restoration, capability contracts (`./capability/EGM.md`), event stream (`./event/EGM.md`), immutable models (`./model/EGM.md`), and provider implementations in `./telegram/EGM.md`, `./mattermost/EGM.md`, and `./email/EGM.md`.

## Interface
- `./capability/EGM.md` - Optional capability interfaces (`MessageSender`, `MessageEditor`, `MessageDeleter`, `ReadStateUpdater`, `HistoryLoader`, `PresenceSupport`, `AvatarSupport`, `AttachmentLoader`, `SelfPresenceUpdater`) and `ConnectorCapability` enum
- `./event/EGM.md` - Sealed `ConnectorEvent` stream and non-blocking `ConnectorEventSink`
- `./model/EGM.md` - JPA-free DTOs (`ConnectorAccountContext`, `ExternalChatDto`, `ExternalMessageDto`, `HistoryPageResult`, etc.)
- `./telegram/EGM.md` - Telegram TDLib connector, session manager, rate-limit guard, and mapper package
- `./mattermost/EGM.md` - Mattermost REST v4 + WebSocket connector package
- `./email/EGM.md` - Email IMAPS/SMTP connector package
- `[MessengerConnector.java:MessengerConnector]` - Provider SPI (`providerType`, `capabilities`, `useThreadRootForReply`, `initialStatus`, `prepareSessionPath`, `isPlaceholderTitle`, `startSession`, `submitAuthStep`, `restoreActiveSession`, `disconnect`, `verifyConnection`, `syncChats`, `resolveChatTitle`)
- `[AbstractMessengerConnector.java:AbstractMessengerConnector]` - Base class providing AAD-bound credential decryption (`readCredentials`), `502 Bad Gateway` error wrapping (`providerError`), and default capability declaration (`capabilities`)
- `[ConnectorCapabilities.java:ConnectorCapabilities]` - Helper resolving `Set<ConnectorCapability>` from implemented capability interfaces on a `MessengerConnector`
- `[ConnectorRegistry.java:ConnectorRegistry]` - Spring-injected `EnumMap` registry (`find`, `getRequired`, `findMessageSender`, `getRequiredMessageSender`, `findMessageEditor`, `getRequiredMessageEditor`, `findMessageDeleter`, `getRequiredMessageDeleter`, `findReadStateUpdater`, `findHistoryLoader`, `getCapabilities`, `supportsEdit`, `supportsDelete`, `supportsRevokeForEveryone`, `supportsOutgoingReadReceipts`)
- `[ConnectorNetworkGuard.java:ConnectorNetworkGuard]` - Shared SSRF guard (`validateHttpUrl`, `validateHostAndPort`)
- `[ActiveAccountProvider.java:ActiveAccountProvider]` - Port interface providing active `ConnectorAccountContext` snapshots to `ConnectorStartupListener` without coupling `connector/` to `repo/`
- `[ConnectorStartupListener.java:ConnectorStartupListener]` - `@EventListener(ApplicationReadyEvent.class)` listener (`onApplicationReady`) restoring `AccountStatus.ACTIVE` sessions with bounded concurrency (`Semaphore`)

## Invariants
- `[ConnectorRegistry.java:ConnectorRegistry.getRequired]` - Throws `501 NOT_IMPLEMENTED` if no `MessengerConnector` bean is registered for the requested `ProviderType`
- `[AbstractMessengerConnector.java:AbstractMessengerConnector.readCredentials]` - Requires non-blank `encryptedCredentials` and decrypts using `AccountService.aadContext(userId, provider)`
- `[ConnectorNetworkGuard.java:ConnectorNetworkGuard.validateHostAndPort]` - Enforces port range `1..65535` and unconditionally blocks `anyLocal` (`0.0.0.0`), `linkLocal`, and `multicast` addresses; also blocks `loopback`, `siteLocal`, CGNAT (`100.64.0.0/10`), `0.0.0.0/8`, and IPv6 ULA (`fc00::/7`) addresses unless `app.security.allow-private-hosts=true` (enabled in `application-dev.yml`)

## Side Effects
- `[ConnectorStartupListener.java:ConnectorStartupListener.onApplicationReady]` - Queries `ActiveAccountProvider.findActiveAccounts()` (implemented by `JpaActiveAccountProvider`) and spawns virtual threads (capped by `Semaphore`) to invoke `MessengerConnector.restoreActiveSession`

## Verification
- Run: `mvn test`
