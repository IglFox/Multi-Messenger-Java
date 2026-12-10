# Документация проекта «Мультимессенджер-агрегатор»

Папка `docs/` содержит материалы для проектирования, разработки и оформления пояснительной записки по ГОСТ согласно [курсовая.PDF](./assets/курсовая.PDF).

## Содержание

1. [specification.md](./specification.md) — спецификация требований к ПО (SRS по шаблону Вигерса).
2. [architecture.md](./architecture.md) — архитектура системы, выбор стека и работа Spring/ORM поверх Java Core (для защиты).
3. [database.md](./database.md) — описание 6 таблиц БД, связей, ограничений целостности и миграций Flyway.
4. [use-cases.md](./use-cases.md) — бизнес-сущности, роли и 12 автоматизированных бизнес-процессов (`UC-1`…`UC-12`).

## Архитектурные решения (ADR)

- [ADR-001](./decisions/ADR-001-backend-spring-postgresql.md) — Java 21 + Spring Boot + PostgreSQL 16 + Flyway.
- [ADR-002](./decisions/ADR-002-messenger-integrations.md) — выбор каналов: Telegram (TDLib) + Mattermost + Email.
- [ADR-003](./decisions/ADR-003-auth-and-realtime.md) — Stateless JWT, `JwtAuthFilter` без двойной регистрации, STOMP и React.
- [ADR-004](./decisions/ADR-004-websocket-stomp-and-async-connectors.md) — STOMP `ChannelInterceptor`, `/error` в `SecurityConfig` и `IncomingMessageEvent` → `MessageService.onIncomingMessage`.
- [ADR-005](./decisions/ADR-005-monorepo-frontend-vite-proxy.md) — монорепозиторий (`frontend/`) и Vite-прокси для `/api` и `/ws`.
- [ADR-006](./decisions/ADR-006-db-idempotency-tx-isolation-and-storage.md) — изоляция сетевого I/O от транзакций БД, идемпотентность и вложения.
- [ADR-007](./decisions/ADR-007-unified-threads-and-replies.md) — унифицированные ответы и треды (`reply_to_external_id`, `thread_root_external_id`, `reply_preview`).
- [ADR-008](./decisions/ADR-008-frontend-shadcn-mattermost-layout.md) — UI в стиле Mattermost на базе `shadcn/ui`, изоляция тредов и `externalMessageId` в `MessageDto`.
- [ADR-009](./decisions/ADR-009-connector-spi-unification-and-ssrf-guard.md) — унификация SPI коннекторов, `ConnectorStartupListener`, `ConnectorNetworkGuard` (SSRF) и `app.cors.allowed-origins`.
- [ADR-010](./decisions/ADR-010-avatars-mutable-names-and-presence.md) — локальное кэширование аватарок, обновление имён (TTL + `ensureMember`) и live-статусы (`/user/queue/presence`).
- [ADR-011](./decisions/ADR-011-docker-single-origin-and-lazy-telegram-avatars.md) — multi-stage Docker (Single-Origin SPA, `linux_amd64_gnu_ssl3`, `.env` + named volumes) и ленивая фоновая синхронизация аватарок Telegram с circuit-breaker.
- [ADR-012](./decisions/ADR-012-tdlib-rate-limit-guard-and-lazy-history.md) — персистентный `TelegramRateLimitGuard` (миграция `V6`), изоляция `connector/` (Capability Pattern), `IngestionService`, `HistorySyncService` и ленивая история.
- [ADR-013](./decisions/ADR-013-clean-connector-base-and-capabilities.md) — чистая база слоя коннекторов (`ConnectorCapabilities`, `prepareSessionPath`, `isPlaceholderTitle` и устранение утечек провайдеров из `service/` и `repo/`).
- [ADR-014](./decisions/ADR-014-browser-driven-self-presence.md) — управление собственным онлайн-статусом по активности вкладки (`SelfPresenceService`, `SelfPresenceUpdater`, миграция `V7`) и сосуществование с родными клиентами.
- [ADR-015](./decisions/ADR-015-frontend-scroll-media-preview-and-composer-focus.md) — оптимизация скролла ленты, клиентский LRU-кэш медиа (`mediaCache.js`), предпросмотр картинок, плеер ГС (`VoicePlayer.jsx`) и сохранение фокуса ввода.
- [ADR-016](./decisions/ADR-016-message-lifecycle-and-read-state.md) — жизненный цикл сообщений (редактирование, soft-delete с очисткой `./uploads`), watermarks прочтения и capability-флаги (`V8`).
- [ADR-017](./decisions/ADR-017-telegram-history-attachment-sync.md) — последовательная загрузка вложений Telegram при синхронизации истории под `TelegramRateLimitGuard`.
- [ADR-018](./decisions/ADR-018-jpa-modifying-and-lazy-dto-safety.md) — отказ от `clearAutomatically = true`, `UPDATE ... RETURNING` для `unread_count` и передача `ProviderType` в `MessageDto.from(...)` без `LAZY`-обхода.

## Диаграммы

- [use-case.puml](./use-case.puml) — актуальная Use Case диаграмма (12 сценариев: Telegram, Mattermost, Email).
- [er.puml](./er.puml) — ER-диаграмма на 6 таблиц (базовые колонки `V1`–`V6`; `V7`–`V8` описаны в [database.md](./database.md)).
- [bpmn/](./bpmn/README.md) — схемы бизнес-процессов в нотации **BPMN 2.0** (для отчёта).
