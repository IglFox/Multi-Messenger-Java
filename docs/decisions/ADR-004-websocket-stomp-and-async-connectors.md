# ADR-004: WebSocket (STOMP), обработка `/error` и фоновые события коннекторов

## Status
Accepted

## Date
2026-12-04

## Context
Коннекторы (`TelegramConnector`, а далее `MattermostConnector` и `EmailConnector`) получают события в фоновых потоках вне HTTP-запросов. Необходимо:
1. Безопасно доставлять входящие сообщения и статусы авторизации на клиент в реальном времени.
2. Сохранять входящие сообщения в PostgreSQL внутри транзакции.
3. Не терять реальные HTTP-коды ошибок (`400`, `409`, `503`) при внутренних редиректах Tomcat.

## Decision
1. **STOMP-аутентификация через `ChannelInterceptor`:** HTTP-handshake `/ws/**` открыт в `SecurityConfig`, а проверка JWT выполняется в `WebSocketConfig` при получении STOMP-фрейма `CONNECT` (заголовок `Authorization: Bearer <jwt>`). Персональная доставка идёт через `SimpMessagingTemplate.convertAndSendToUser(userId, "/queue/...", ...)`.
2. **Открытый `/error` в `SecurityConfig`:** добавлен в `.permitAll()`, чтобы при исключении в контроллере/сервисе внутренний forward Tomcat на `/error` не перехватывался Spring Security как `401 Unauthorized`.
3. **Событийный мост `IncomingMessageEvent` → `MessageService.onIncomingMessage`:** фоновые потоки коннекторов не работают с JPA напрямую, а публикуют Spring-событие `IncomingMessageEvent` через `ApplicationEventPublisher`; слушатель `@EventListener` в `MessageService` сохраняет сообщение через `TransactionTemplate` (после скачивания вложений), чтобы гарантировать консистентность БД без удержания соединений во время сетевого I/O. Для Telegram chatId `< 0` при автосоздании чата определяется как `ChatType.GROUP`, а `/sync` актуализирует `type` и `title`.

## Alternatives Considered

### Передача JWT в query-параметре `/ws?token=...`
- Минусы: токен попадает в access-логи серверов и историю браузера.
- Отклонено в пользу заголовка в STOMP `CONNECT`.

### Вызов репозиториев напрямую из `TelegramConnector`
- Минусы: отсутствие единой транзакции на создание чата + сообщения + обновление `last_message_at`, риск `LazyInitializationException` при маппинге `MessageDto`.
- Отклонено в пользу `IncomingMessageEvent` + `MessageService.onIncomingMessage`.

## Consequences
- Реалтайм-уведомления изолированы по `userId` в `/user/queue/messages` и `/user/queue/accounts`.
- Ошибки `400`/`409`/`503` возвращаются клиенту (Insomnia / React) с реальным статусом и JSON-телом.
