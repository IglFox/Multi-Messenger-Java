# event

## Overview
Provides the unified asynchronous event contract (`ConnectorEvent`) and non-blocking per-account FIFO dispatcher (`ConnectorEventSink`) from connectors to the service layer (`IngestionService`).

## Interface
- `[ConnectorEvent.java:ConnectorEvent]` - Sealed event hierarchy (`MessageUpsertedEvent`, `MessageEditedEvent`, `MessageDeletedEvent`, `ChatUpsertedEvent`, `ChatReadStateUpdatedEvent`, `PresenceUpdatedEvent`, `AccountStatusChangedEvent`, `AccountRateLimitedEvent`, `SelfPresenceChangedEvent`)
- `[ConnectorEventSink.java:ConnectorEventSink]` - Per-account `BlockingQueue` + virtual-thread FIFO dispatcher (`publish`, `shutdown`) publishing via `ApplicationEventPublisher`

## Invariants
- `[ConnectorEventSink.java:ConnectorEventSink]` - Guarantees TDLib callbacks and Mattermost WebSocket threads never block on database transactions while preserving per-account FIFO ordering.
- `[ConnectorEvent.java:ConnectorEvent]` - Carries only `accountId` and immutable DTO/enum payloads, never JPA entities.

## Side Effects
- `[ConnectorEventSink.java:ConnectorEventSink]` - Spawns per-account virtual-thread consumers and dispatches Spring application events consumed by `IngestionService`.

## Verification
- Run: `mvn test`
