# Backend Test Suite (`src/test`)

## Overview
JUnit 5, Mockito, and ArchUnit test suite verifying architectural layer boundaries, connector/service invariants, encryption, and SSRF protection without requiring a live PostgreSQL instance or TDLib natives.

## Interface
- `java/ru/net/messenger/ArchitectureRulesTest.java` — ArchUnit suite enforcing package isolation: `connector` cannot depend on `repo`, `web`, or `jakarta.persistence`; `web` cannot depend on `connector`; `service` cannot depend on `connector.telegram`, `connector.mattermost`, or `connector.email`.
- `java/ru/net/messenger/connector/*` — Unit tests for `ConnectorNetworkGuard`, `ConnectorEventSink`, `TelegramRateLimitGuard`, `TelegramConnector`, `MattermostConnector`, and `EmailConnector`.
- `java/ru/net/messenger/service/*` — Unit tests for `CryptoService`, `AccountService`, `ChatService`, `MessageService`, `IngestionService`, `HistorySyncService`, `FileService`, and `SelfPresenceService`.

## Invariants
- `ArchitectureRulesTest` fails the build if any class violates the `connector` / `service` / `web` / `repo` dependency boundaries.
- Service and connector tests run offline using Mockito mocks (with `-javaagent` configured in `pom.xml` Surefire for Java 21).

## Side Effects
- None (in-memory mocks and temporary test directories via `@TempDir`).

## Verification
- Run: `mvn test`
