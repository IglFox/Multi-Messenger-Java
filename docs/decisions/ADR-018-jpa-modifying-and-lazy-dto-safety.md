# ADR-018: Безопасность `@Modifying`-запросов и исключение `LAZY`-обходов при сборке `MessageDto`

* **Статус:** Принято и реализовано
* **Дата:** 2026-12-10
* **Связанные решения:** [ADR-006](./ADR-006-db-idempotency-tx-isolation-and-storage.md), [ADR-012](./ADR-012-tdlib-rate-limit-guard-and-lazy-history.md), [ADR-016](./ADR-016-message-lifecycle-and-read-state.md)

## Контекст

1. При обработке входящих real-time сообщений (`IngestionService.ingestMessage`) возникала ошибка `LazyInitializationException: Could not initialize proxy [ru.net.messenger.domain.ConnectedAccount#...] - no session`, из-за чего транзакция `TransactionTemplate` откатывалась, а входящие сообщения не сохранялись в PostgreSQL и не отправлялись в STOMP.
2. Причина состояла в сочетании двух факторов:
   * Метод `ChatRepository.incrementUnreadCount` был помечен `@Modifying(clearAutomatically = true, flushAutomatically = true)`. Флаг `clearAutomatically = true` вызывал `EntityManager.clear()` сразу после `UPDATE`, отсоединяя (`detach`) уже загруженные сущности `Chat` и `Message` внутри той же транзакции.
   * После этого `MessageDto.from(saved)` обращался к `message.getChat().getConnectedAccount().getProvider()` на отсоединенной сущности `Chat` с неинициализированным `LAZY`-прокси `ConnectedAccount` (что также порождало лишний `SELECT` к `connected_accounts` на каждое входящее сообщение даже при активной сессии).
3. Простая перестановка `MessageDto.from(saved)` до `incrementUnreadCount` не устраняла первопричину и оставляла риск повторения бага в других методах репозиториев с `clearAutomatically = true`.

## Решение

1. **Аудит и исправление `@Modifying`-методов в `ru.net.messenger.repo.*`:**
   * В [`ChatRepository`](../../src/main/java/ru/net/messenger/repo/ChatRepository.java) и [`ConnectedAccountRepository`](../../src/main/java/ru/net/messenger/repo/ConnectedAccountRepository.java) у `@Modifying`-методов (`updateSyncState`, `upsertChat`, `updateRateLimit`) убран `clearAutomatically = true` и сохранён `flushAutomatically = true`, чтобы перед выполнением `UPDATE`/`INSERT` сбрасывались ожидающие изменения без отсоединения уже загруженных JPA-сущностей.
   * `ChatRepository.incrementUnreadCount(Long chatId)` переведён на нативный PostgreSQL-запрос `UPDATE chats SET unread_count = unread_count + 1 WHERE id = :chatId RETURNING unread_count`, возвращающий актуальное значение счётчика за один round-trip без очистки `EntityManager` и повторного `findById`.
2. **Устранение скрытого обхода `LAZY`-прокси в `MessageDto` и `IngestionService`:**
   * В [`MessageDto`](../../src/main/java/ru/net/messenger/dto/MessageDto.java) добавлены перегрузки `from(Message, ProviderType)` и `from(Message, ProviderType, List<AttachmentDto>)`, принимающие уже известный `ProviderType` без обращения к `message.getChat().getConnectedAccount().getProvider()`.
   * `IngestionService.ingestMessage`, `ingestHistoryBatch` и `ingestHistoryPerMessageFallback` передают известный `provider` напрямую; уведомления `RealtimeEventService` по-прежнему отправляются строго после завершения транзакции `TransactionTemplate`.
3. **Интеграционная проверка на реальном PostgreSQL 16 + Hibernate (`ddl-auto=validate`):**
   * В [`IngestionPipelineIntegrationTest`](../../src/test/java/ru/net/messenger/service/IngestionPipelineIntegrationTest.java) добавлен тест `shouldPersistRealtimeIncomingMessageAndIncrementUnreadCountWithoutLazyInitFailure` на Testcontainers (`postgres:16-alpine` + Flyway), воспроизводящий real-time `ingestMessage` с `incrementUnreadCount` и проверкой состояния в БД и вызовов `RealtimeEventService`.
   * Версия Testcontainers в [`pom.xml`](../../pom.xml) зафиксирована на `1.21.4` для совместимости с Docker Engine 29+ (`minAPI=1.40`).

## Альтернативы

* **Перестановка `MessageDto.from(saved)` до вызова `incrementUnreadCount`:** отклонена, так как маскирует проблему `clearAutomatically = true` и оставляет лишний `SELECT` к `connected_accounts`.
* **Перевод `Chat.connectedAccount` на `FetchType.EAGER`:** отклонён из-за деградации производительности и риска каскадных загрузок во всех запросах к `chats`.

## Последствия

* Транзакции `IngestionService` не теряют контекст персистентности при `UPDATE`-запросах и не выполняют лишний запрос к `connected_accounts` на каждое входящее сообщение.
* При добавлении новых `@Modifying`-методов в `repo/` следует избегать `clearAutomatically = true`, если в той же транзакции продолжается работа с ранее загруженными сущностями, и использовать `UPDATE ... RETURNING` для получения обновлённых скалярных значений.
