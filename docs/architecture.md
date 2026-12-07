# Архитектура системы

«Мультимессенджер-агрегатор» представляет собой клиент-серверное веб-приложение на Java 21 и Spring Boot, объединяющее личные чаты Telegram, рабочие каналы Mattermost и почтовые ящики Email в едином интерфейсе. Подробные обоснования технических решений приведены в [оглавлении документации](./README.md) и архитектурных записях [ADR-001](./decisions/ADR-001-backend-spring-postgresql.md)–[ADR-009](./decisions/ADR-009-connector-spi-unification-and-ssrf-guard.md).

## 1. Общая схема взаимодействия

```text
Browser (React 19 + Vite + Tailwind CSS v4 + shadcn/ui + STOMP)
   │  REST (JSON, Authorization: Bearer <JWT>) через Vite proxy (/api → :8080)
   │  WebSocket (STOMP /ws) через Vite proxy (/ws → :8080)
   ▼
Spring Boot (Embedded Tomcat + Java 21 Virtual Threads)
   ├── SecurityFilterChain (JwtAuthFilter — OncePerRequestFilter, permitAll: /api/auth/register|login, /api/health, /ws/**, /error)
   ├── WebSocketConfig (STOMP /ws, ChannelInterceptor проверки JWT, RealtimeEventService → /user/queue/*)
   ├── Web / REST Controllers (Auth, User, Account, Chat, Message, File, Health)
   ├── Services (TransactionTemplate / @Transactional, CryptoService AES-256-GCM)
   ├── ConnectorRegistry (Telegram TDLib / Mattermost REST+WS / Email IMAPS+SMTP) ──▶ IncomingMessageEvent ──▶ MessageService (@EventListener)
   ├── FileService → Local Storage (./uploads — вложения /api/files, ≤ 10 МБ, проверка userId)
   └── Spring Data JPA (JDK Proxy) → Hibernate (validate) → HikariCP / JDBC → PostgreSQL 16 (Flyway)
```

## 2. Механизмы Spring и ORM поверх Java Core

В соответствии с требованиями [курсовая.PDF](./assets/курсовая.PDF), ниже зафиксирована связь используемых аннотаций с базовыми механизмами Java Core:

- **IoC-контейнер и внедрение зависимостей:** `ApplicationContext` хранит экземпляры бинов (реестр синглтонов на базе `ConcurrentHashMap`). С помощью **Java Reflection API** Spring обнаруживает классы с `@Service`, `@Repository`, `@RestController` и вызывает их конструкторы, передавая необходимые зависимости.
- **Прокси и управление транзакциями:** методы с `@Transactional` оборачиваются в динамические прокси (CGLIB / JDK Proxy), которые открывают JDBC-транзакцию (`setAutoCommit(false)`), выполняют метод и фиксируют (`commit()`) либо откатывают (`rollback()`) изменения. Сетевые вызовы к внешним мессенджерам (`AccountService`, `ChatService`, `MessageService`) вынесены за пределы транзакций через `TransactionTemplate`, чтобы не удерживать соединения пула HikariCP ([ADR-006](./decisions/ADR-006-db-idempotency-tx-isolation-and-storage.md)).
- **Spring MVC и встроенный сервер:** Tomcat обрабатывает входящие HTTP-запросы на виртуальных потоках Java 21 (`spring.threads.virtual.enabled=true` / `Thread.ofVirtual()`) и передаёт их в единый `DispatcherServlet`, который маршрутизирует вызовы в контроллеры (`AuthController`, `UserController`, `AccountController`, `ChatController`, `MessageController`, `FileController`, `HealthController`), а библиотека Jackson выполняет сериализацию DTO в JSON.
- **Безопасность, ошибки и WebSocket:** `JwtAuthFilter` ([ADR-003](./decisions/ADR-003-auth-and-realtime.md)) проверяет HMAC-SHA256 подпись токена и помещает идентификатор пользователя (`userId`) в `SecurityContextHolder`; эндпоинт `/error` открыт в `SecurityConfig`, чтобы ошибки `400`/`409`/`503` не маскировались под `401` ([ADR-004](./decisions/ADR-004-websocket-stomp-and-async-connectors.md)). В `WebSocketConfig` origin ограничивается через `app.cors.allowed-origins`, а проверка JWT выполняется на STOMP-фрейме `CONNECT` в `ChannelInterceptor`, после чего `RealtimeEventService` направляет новые сообщения и статусы сессий в персональные очереди `/user/queue/messages` и `/user/queue/accounts`. `ConnectorNetworkGuard` ([ADR-009](./decisions/ADR-009-connector-spi-unification-and-ssrf-guard.md)) защищает исходящие вызовы `MattermostConnector` и `EmailConnector` от SSRF (`app.security.allow-private-hosts=false` в prod, `true` в dev).
- **Доступ к данным и идемпотентность:** поверх **JDBC** и пула **HikariCP** работает **Hibernate**, преобразующий `@Entity`-классы в `PreparedStatement`, а **Spring Data JPA** генерирует реализации репозиториев через `java.lang.reflect.Proxy`. Схема БД управляется миграциями Flyway ([database.md](./database.md)), Hibernate работает в режиме `ddl-auto: validate`. Дублирование сообщений при гонке REST и WS исключено частичным уникальным индексом `uq_messages_chat_external_id` ([ADR-006](./decisions/ADR-006-db-idempotency-tx-isolation-and-storage.md)).
- **Хранение вложений:** `FileService` сохраняет файлы с UUID-префиксом в `./uploads` (лимит 10 МБ, проверка принадлежности `userId` и защита от path traversal) и выдаёт их через `GET /api/files/{id}` с заголовками `Content-Disposition: attachment` и `X-Content-Type-Options: nosniff`. При удалении аккаунта (`AccountService.deleteAccount`) физические файлы также удаляются с диска.

## 3. Расширяемая подсистема коннекторов и фронтенд

- **Единый контракт:** каждый провайдер (`TELEGRAM`, `MATTERMOST`, `EMAIL`) реализует интерфейс `MessengerConnector` и наследуется от `AbstractMessengerConnector`, который инкапсулирует расшифровку учётных данных через `CryptoService` (AES-256-GCM с AAD-контекстом `user:<userId>:<PROVIDER>`) и провайдер-специфичное сопоставление ошибок в `ResponseStatusException`.
- **Автоматическая регистрация и исключения:** `ConnectorRegistry` собирает все `List<MessengerConnector>` через Spring DI, изолируя `AccountService`, `ChatService`, `MessageService`, `FileController` и `ConnectorStartupListener` от конкретных реализаций. Для единой модели тредов используется флаг `useThreadRootForReply()` и поля `reply_to_external_id`, `thread_root_external_id`, `reply_preview` ([ADR-007](./decisions/ADR-007-unified-threads-and-replies.md)).
- **Приём событий (Push vs Pull) и автовосстановление:** входящие обновления от `TelegramConnector` (`ru.net.messenger.connector.telegram`: `TelegramConnector`, `TelegramSessionManager`, `TelegramMapper`) и `MattermostConnector` (WebSocket) публикуются через `ApplicationEventPublisher` как `IncomingMessageEvent` и обрабатываются транзакционно в `MessageService.onIncomingMessage` (`@EventListener`) с последующим push в `RealtimeEventService`; почта (`EmailConnector`, IMAPS/SMTP) подтягивается по запросу при синхронизации (`UC-7`). При старте приложения `ConnectorStartupListener` (`ApplicationReadyEvent`) восстанавливает `ACTIVE`-сессии на виртуальных потоках.
- **Жизненный цикл:** при завершении работы приложения коннекторы закрывают активные сессии в `@PreDestroy`.
- **Фронтенд ([ADR-005](./decisions/ADR-005-monorepo-frontend-vite-proxy.md), [ADR-008](./decisions/ADR-008-frontend-shadcn-mattermost-layout.md)):** React 19 SPA в `frontend/` с 3-колоночной компоновкой Mattermost на базе `shadcn/ui` (Radix UI + Tailwind CSS v4): `TopBar`, `ChatSidebar`, `MessageList`/`MessageComposer` и правая панель `ThreadPanel`.

## 4. Ограничения развёртывания

- **Single-node stateful:** активные сессии TDLib (`./tdlib-sessions`), WebSocket-подключения `MattermostConnector` в памяти и локальное хранилище `./uploads` предполагают развёртывание бэкенда на одном узле.
- **Нативная зависимость TDLib:** артефакт `tdlight-natives` в `pom.xml` зафиксирован под платформу `windows_amd64` ([ADR-001](./decisions/ADR-001-backend-spring-postgresql.md)).
