# Архитектура системы

«Мультимессенджер-агрегатор» представляет собой клиент-серверное веб-приложение на Java 21 и Spring Boot, объединяющее личные чаты Telegram, рабочие каналы Mattermost и почтовые ящики Email в едином интерфейсе. Подробные обоснования технических решений приведены в [оглавлении документации](./README.md) и архитектурных записях [ADR-001](./decisions/ADR-001-backend-spring-postgresql.md)–[ADR-012](./decisions/ADR-012-tdlib-rate-limit-guard-and-lazy-history.md).

## 1. Общая схема взаимодействия

```text
Browser (React 19 + Vite + Tailwind CSS v4 + shadcn/ui + STOMP)
   │  Dev: Vite proxy (/api, /ws → :8080) | Prod: Single-Origin SPA (src/main/resources/static → :8080)
   │  REST (JSON, Authorization: Bearer <JWT>) + WebSocket (STOMP /ws)
   ▼
Spring Boot (Embedded Tomcat + Java 21 Virtual Threads)
   ├── SecurityFilterChain (JwtAuthFilter — OncePerRequestFilter, permitAll: /, /index.html, /assets/**, /favicon.ico, /api/auth/register|login, /api/health, /ws/**, /error)
   ├── WebSocketConfig (STOMP /ws, ChannelInterceptor проверки JWT, RealtimeEventService → /user/queue/messages|accounts|presence)
   ├── Web / REST Controllers (Auth, User, Account, Chat, Message, File, Health)
   ├── Services (TransactionTemplate / @Transactional, IngestionService, HistorySyncService, CryptoService)
   ├── ConnectorRegistry (Telegram TDLib + TelegramRateLimitGuard / Mattermost REST+WS / Email IMAPS+SMTP) ──▶ ConnectorEventSink ──▶ IngestionService (@EventListener)
   ├── FileService → Local Storage (./uploads — вложения /api/files и аватарки ./uploads/avatars/, ≤ 10 МБ, проверка userId)
   └── Spring Data JPA (JDK Proxy) → Hibernate (validate) → HikariCP / JDBC → PostgreSQL 16 (Flyway)
```

## 2. Механизмы Spring и ORM поверх Java Core

В соответствии с требованиями [курсовая.PDF](./assets/курсовая.PDF), ниже зафиксирована связь используемых аннотаций с базовыми механизмами Java Core:

- **IoC-контейнер и внедрение зависимостей:** `ApplicationContext` хранит экземпляры бинов (реестр синглтонов на базе `ConcurrentHashMap`). С помощью **Java Reflection API** Spring обнаруживает классы с `@Service`, `@Repository`, `@RestController` и вызывает их конструкторы, передавая необходимые зависимости.
- **Прокси и управление транзакциями:** методы с `@Transactional` оборачиваются в динамические прокси (CGLIB / JDK Proxy), которые открывают JDBC-транзакцию (`setAutoCommit(false)`), выполняют метод и фиксируют (`commit()`) либо откатывают (`rollback()`) изменения. Сетевые вызовы к внешним мессенджерам (`AccountService`, `ChatService`, `MessageService`) вынесены за пределы транзакций через `TransactionTemplate`, чтобы не удерживать соединения пула HikariCP ([ADR-006](./decisions/ADR-006-db-idempotency-tx-isolation-and-storage.md)).
- **Spring MVC и встроенный сервер:** Tomcat обрабатывает входящие HTTP-запросы на виртуальных потоках Java 21 (`spring.threads.virtual.enabled=true` / `Thread.ofVirtual()`) и передаёт их в единый `DispatcherServlet`, который маршрутизирует вызовы в контроллеры (`AuthController`, `UserController`, `AccountController`, `ChatController`, `MessageController`, `FileController`, `HealthController`), а библиотека Jackson выполняет сериализацию DTO в JSON.
- **Безопасность, ошибки и WebSocket:** `JwtAuthFilter` ([ADR-003](./decisions/ADR-003-auth-and-realtime.md)) проверяет HMAC-SHA256 подпись токена и помещает идентификатор пользователя (`userId`) в `SecurityContextHolder`; эндпоинт `/error` открыт в `SecurityConfig`, чтобы ошибки `400`/`409`/`503` не маскировались под `401` ([ADR-004](./decisions/ADR-004-websocket-stomp-and-async-connectors.md)), а в production разрешены статические маршруты SPA (`/`, `/index.html`, `/assets/**`, `/favicon.ico`, [ADR-011](./decisions/ADR-011-docker-single-origin-and-lazy-telegram-avatars.md)). В `WebSocketConfig` origin ограничивается через `app.cors.allowed-origins`, а проверка JWT выполняется на STOMP-фрейме `CONNECT` в `ChannelInterceptor`, после чего `RealtimeEventService` направляет новые сообщения, статусы сессий и live-статусы присутствия в персональные очереди `/user/queue/messages`, `/user/queue/accounts` и `/user/queue/presence` ([ADR-010](./decisions/ADR-010-avatars-mutable-names-and-presence.md)). `ConnectorNetworkGuard` ([ADR-009](./decisions/ADR-009-connector-spi-unification-and-ssrf-guard.md)) защищает исходящие вызовы `MattermostConnector` и `EmailConnector` от SSRF (`app.security.allow-private-hosts=false` в prod, `true` в dev).
- **Доступ к данным и идемпотентность:** поверх **JDBC** и пула **HikariCP** работает **Hibernate**, преобразующий `@Entity`-классы в `PreparedStatement`, а **Spring Data JPA** генерирует реализации репозиториев через `java.lang.reflect.Proxy`. Схема БД управляется миграциями Flyway ([database.md](./database.md)), Hibernate работает в режиме `ddl-auto: validate`. Дублирование сообщений при гонке REST и WS исключено частичным уникальным индексом `uq_messages_chat_external_id` ([ADR-006](./decisions/ADR-006-db-idempotency-tx-isolation-and-storage.md)).
- **Хранение вложений и аватарок:** `FileService` сохраняет файлы с UUID-префиксом в `./uploads` (лимит 10 МБ, проверка принадлежности `userId` и защита от path traversal) и выдаёт их через `GET /api/files/{id}` с заголовками `Content-Disposition: attachment` и `X-Content-Type-Options: nosniff`; кэшированные аватарки чатов и участников хранятся в `./uploads/avatars/` и раздаются через `GET /api/chats/{id}/avatar` и `GET /api/files/members/{id}/avatar` ([ADR-010](./decisions/ADR-010-avatars-mutable-names-and-presence.md)). При удалении аккаунта (`AccountService.deleteAccount`) физические файлы также удаляются с диска.

## 3. Расширяемая подсистема коннекторов и фронтенд

- **Единый контракт и Capability Pattern ([ADR-012](./decisions/ADR-012-tdlib-rate-limit-guard-and-lazy-history.md)):** каждый провайдер (`TELEGRAM`, `MATTERMOST`, `EMAIL`) реализует базовый `MessengerConnector` поверх изолированных моделей `connector/model/` (`ConnectorAccountContext`, `ExternalChatDto`, `ExternalMessageDto`, `LoadHistoryCommand`, `HistoryPageResult`) и опциональные capability-интерфейсы (`MessageSender`, `HistoryLoader`, `PresenceSupport`, `AvatarSupport`). Пакет `connector/` не зависит от `repo/`, `web/` и `jakarta.persistence` (проверяется в `ArchitectureRulesTest`).
- **Автоматическая регистрация и исключения:** `ConnectorRegistry` собирает все `List<MessengerConnector>` через Spring DI и предоставляет доступ к capability (`findMessageSender`, `findHistoryLoader`). Для единой модели тредов используется флаг `useThreadRootForReply()` и поля `reply_to_external_id`, `thread_root_external_id`, `reply_preview` ([ADR-007](./decisions/ADR-007-unified-threads-and-replies.md)).
- **Приём событий и ленивая история:** входящие обновления публикуются через неблокирующий `ConnectorEventSink` (`sealed interface ConnectorEvent`) и обрабатываются в `IngestionService`. Старая история загружается лениво по курсору через `POST /api/chats/{id}/history/load` (`HistorySyncService` с single-flight защитой по `chatId`), а `TelegramRateLimitGuard` обеспечивает персистентную защиту от `429` (`rate_limit_until`) и двухфазную загрузку `GetChatHistory` (`onlyLocal = true` → `onlyLocal = false`). При старте приложения `ConnectorStartupListener` восстанавливает `ACTIVE`-сессии через порт `ActiveAccountProvider`.
- **Жизненный цикл:** при завершении работы приложения коннекторы закрывают активные сессии в `@PreDestroy`.
- **Фронтенд ([ADR-005](./decisions/ADR-005-monorepo-frontend-vite-proxy.md), [ADR-008](./decisions/ADR-008-frontend-shadcn-mattermost-layout.md)):** React 19 SPA в `frontend/` с 3-колоночной компоновкой Mattermost на базе `shadcn/ui` (Radix UI + Tailwind CSS v4): `TopBar`, `ChatSidebar`, `MessageList`/`MessageComposer` и правая панель `ThreadPanel`.

## 4. Ограничения развёртывания

- **Single-node stateful:** активные сессии TDLib (`./tdlib-sessions`), WebSocket-подключения и кэш статусов `MattermostConnector` (`lastKnownStatuses`), фоновая синхронизация аватарок Telegram (`avatarSyncInProgress`) и локальное хранилище `./uploads` (включая `./uploads/avatars/`) предполагают развёртывание бэкенда на одном узле.
- **Нативная зависимость TDLib:** артефакт `tdlight-natives` в `pom.xml` параметризован через `${tdlight.classifier}` (по умолчанию `windows_amd64`, в `Dockerfile` собирается с `linux_amd64_gnu_ssl3`, при запуске Docker на Windows сессии TDLib должны находиться в именованном Linux-томе `tdlib_sessions`, [ADR-011](./decisions/ADR-011-docker-single-origin-and-lazy-telegram-avatars.md)).
