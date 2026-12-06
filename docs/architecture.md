# Архитектура системы

«Мультимессенджер-агрегатор» представляет собой клиент-серверное веб-приложение на Java 21 и Spring Boot, объединяющее личные чаты Telegram, рабочие каналы Mattermost и почтовые ящики Email в едином интерфейсе. Подробные обоснования технических решений приведены в [оглавлении документации](./README.md) и архитектурных записях [ADR-001](./decisions/ADR-001-backend-spring-postgresql.md)–[ADR-008](./decisions/ADR-008-frontend-shadcn-mattermost-layout.md).

## 1. Общая схема взаимодействия

```text
Browser (React + Vite + Tailwind + STOMP)
   │  REST (JSON, Authorization: Bearer <JWT>)
   │  WebSocket (STOMP /ws)
   ▼
Spring Boot (Embedded Tomcat + Virtual Threads Java 21)
   ├── SecurityFilterChain (JwtAuthFilter — OncePerRequestFilter)
   ├── Web / REST Controllers (@RestController, Jackson)
   ├── Services (@Service, TransactionTemplate / @Transactional)
   ├── ConnectorRegistry (Telegram TDLib / Mattermost REST+WS / Email IMAP+SMTP)
   ├── FileService → Local Storage (./uploads — вложения /api/files)
   └── Spring Data JPA (JDK Proxy) → Hibernate → HikariCP / JDBC → PostgreSQL 16
```

## 2. Механизмы Spring и ORM поверх Java Core

В соответствии с требованиями [курсовая.PDF](../курсовая.PDF), ниже зафиксирована связь используемых аннотаций с базовыми механизмами Java Core:

- **IoC-контейнер и внедрение зависимостей:** `ApplicationContext` хранит экземпляры бинов (включая `ConcurrentHashMap`-реестр). С помощью **Java Reflection API** Spring обнаруживает классы с `@Service`, `@Repository`, `@RestController` и вызывает их конструкторы, передавая необходимые зависимости.
- **Прокси и управление транзакциями:** методы с `@Transactional` оборачиваются в динамические прокси (CGLIB / JDK Proxy), которые открывают JDBC-транзакцию (`setAutoCommit(false)`), выполняют метод и фиксируют (`commit()`) либо откатывают (`rollback()`) изменения. Сетевые вызовы к внешним мессенджерам (`MessageService`, `ChatService`) вынесены за пределы транзакций через `TransactionTemplate`, чтобы не удерживать соединения пула HikariCP.
- **Spring MVC и встроенный сервер:** Tomcat обрабатывает входящие HTTP-запросы на виртуальных потоках Java 21 (`VirtualThread`) и передаёт их в единый `DispatcherServlet`, который маршрутизирует вызовы в контроллеры, а библиотека Jackson выполняет сериализацию DTO в JSON.
- **Безопасность и WebSocket:** `JwtAuthFilter` (подробности в [ADR-003](./decisions/ADR-003-auth-and-realtime.md)) проверяет HMAC-SHA256 подпись токена и помещает идентификатор пользователя в `SecurityContextHolder`. В `WebSocketConfig` ([ADR-004](./decisions/ADR-004-websocket-stomp-and-async-connectors.md)) проверка JWT выполняется на STOMP-фрейме `CONNECT` в `ChannelInterceptor`, после чего `RealtimeEventService` направляет сообщения и статусы сессий в персональные очереди `/user/queue/messages` и `/user/queue/accounts`.
- **Доступ к данным и миграции:** поверх **JDBC** и пула **HikariCP** работает **Hibernate**, преобразующий `@Entity`-классы в `PreparedStatement`, а **Spring Data JPA** генерирует реализации репозиториев через `java.lang.reflect.Proxy`. Схема БД управляется миграциями Flyway ([database.md](./database.md)), тогда как Hibernate выполняет проверку соответствия (`ddl-auto: validate`).

## 3. Расширяемая подсистема коннекторов

- **Единый контракт:** каждый провайдер (`TELEGRAM`, `MATTERMOST`, `EMAIL`) реализует интерфейс `MessengerConnector` и наследуется от `AbstractMessengerConnector`, который инкапсулирует расшифровку учётных данных через `CryptoService` (AES-256-GCM с AAD-контекстом) и унифицированную обработку ошибок.
- **Автоматическая регистрация:** `ConnectorRegistry` получает все реализации `List<MessengerConnector>` через механизм внедрения зависимостей Spring, что позволяет добавлять новые каналы связи без изменения сервисов чатов, сообщений, поиска и пересылки.
- **Фоновый приём событий:** входящие обновления от `TelegramConnector` (TDLib) и `MattermostConnector` (WebSocket) передаются в отдельный транзакционный сервис `IncomingMessageService`, а при завершении работы приложения коннекторы закрывают активные сессии в `@PreDestroy`.
