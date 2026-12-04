# Архитектура и работа стека «под капотом»

Документ фиксирует архитектурные решения и объясняет, как используемые фреймворки работают поверх стандартных механизмов **Java Core** (требование из [курсовая.PDF](../курсовая.PDF)).

## 1. Общая схема

```text
Browser (React + Vite + Tailwind + STOMP)
   │  REST (JSON, Authorization: Bearer <JWT>)
   │  WebSocket (STOMP)
   ▼
Spring Boot (Embedded Tomcat + Virtual Threads Java 21)
   ├── SecurityFilterChain (JwtAuthFilter — OncePerRequestFilter)
   ├── Web / REST Controllers (@RestController, Jackson)
   ├── Services (@Service, @Transactional — CGLIB Proxy)
   ├── ConnectorRegistry (Telegram TDLib / Mattermost REST+WS / Email IMAP+SMTP)
   └── Spring Data JPA (JDK Proxy) → Hibernate → HikariCP / JDBC → PostgreSQL 16
```

## 2. Как Spring и ORM работают поверх Java Core

- **IoC-контейнер и DI:** `ApplicationContext` хранит созданные бины (по сути `ConcurrentHashMap<String, Object>`). Через **Java Reflection API** Spring находит классы с `@Service`, `@Repository`, `@RestController` и вызывает конструкторы, передавая зависимости.
- **Прокси и `@Transactional`:** Spring оборачивает сервисы в динамические прокси (CGLIB / JDK Proxy). Прокси открывает JDBC-транзакцию (`setAutoCommit(false)`), выполняет метод сервиса и делает `commit()` или `rollback()` при исключении.
- **Spring MVC и Tomcat:** встроенный Tomcat принимает TCP/HTTP-подключения (в нашем проекте — на **Virtual Threads** Java 21) и передаёт запросы в единый `DispatcherServlet`, который маршрутизирует их в методы контроллеров, а Jackson сериализует DTO в JSON.
- **Spring Security (цепочка фильтров):** `JwtAuthFilter` (наследник `OncePerRequestFilter`, создаётся вручную в `SecurityConfig` без `@Component`) выполняется до `DispatcherServlet`, проверяет HMAC-SHA256 подпись JWT и записывает `userId` в `SecurityContextHolder` (`ThreadLocal`). Путь `/error` открыт в `.permitAll()`, чтобы ошибки сервисов (400/409/503) не превращались в `401`.
- **WebSocket (STOMP):** `WebSocketConfig` проверяет JWT в `ChannelInterceptor` на STOMP-фрейме `CONNECT`, а `RealtimeEventService` пушит события в `/user/queue/messages` и `/user/queue/accounts`. Фоновые события коннекторов сохраняются через отдельный `@Transactional` сервис `IncomingMessageService`.
- **JPA / Hibernate / Spring Data JPA:** под капотом лежит обычный **JDBC** и пул соединений **HikariCP**. Hibernate мапит `@Entity`-классы через Reflection в `PreparedStatement`, а Spring Data JPA через `java.lang.reflect.Proxy` генерирует реализации репозиториев в рантайме.
- **Flyway:** до старта Hibernate применяет версионные SQL-скрипты (`V1__init.sql`, `V2__messenger_schema.sql`) через JDBC, а Hibernate (`ddl-auto: validate`) проверяет совпадение схемы с `@Entity`.

## 3. Паттерн коннекторов (`MessengerConnector` + `AbstractMessengerConnector`)

Каждый внешний провайдер (`TELEGRAM`, `MATTERMOST`, `EMAIL`) реализует единый интерфейс `MessengerConnector` (наследуясь от `AbstractMessengerConnector`, который инкапсулирует расшифровку учётных данных через `CryptoService` с AAD-контекстом и обработку ошибок провайдера). `ConnectorRegistry` автоматически собирает все бины `List<MessengerConnector>` через Spring DI и выбирает нужную реализацию по `ProviderType`. Это позволяет добавлять новые каналы без изменения ядра (чаты, сообщения, поиск, пересылка).
