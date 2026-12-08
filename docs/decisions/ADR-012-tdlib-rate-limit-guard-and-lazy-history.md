# ADR-012: Защита TDLib от 429 (`TelegramRateLimitGuard`), изоляция `connector/` (Capability Pattern), `IngestionService` и ленивая история

* **Статус:** Принято
* **Дата:** 2026-12-08

## Контекст

1. При перезапусках бэкенда и выполнении `POST /api/accounts/{id}/sync` коннектор Telegram (TDLib) вызывал массовые сетевые запросы `GetChatHistory`, `LoadChats` и `DownloadFile` поверх виртуальных потоков, что приводило к ошибкам `429 Too Many Requests` / `FLOOD_WAIT` и длительным блокировкам аккаунта. Существующий circuit-breaker (`ADR-011`) покрывал только фоновую загрузку аватарок и хранился исключительно в памяти.
2. Пакет `connector/` содержал прямые зависимости на `repo/`, `ConnectedAccount` и `RealtimeEventService`, а `web/` (`FileController`) зависел напрямую от `ConnectorRegistry`.

## Решение

1. **Персистентный `TelegramRateLimitGuard` и миграция `V6`:**
   * Миграция `V6__sync_state_and_rate_limits.sql` добавляет в `connected_accounts` колонки `rate_limit_until` (`TIMESTAMPTZ`) и `rate_limit_reason` (`VARCHAR(255)`), а в `chats` — `history_sync_cursor` (`VARCHAR(255)`), `history_fully_synced` (`BOOLEAN NOT NULL DEFAULT FALSE`) и `last_synced_at` (`TIMESTAMPTZ`).
   * `TelegramRateLimitGuard` парсит `retry after N` (fallback 60s), сохраняет блокировку с буфером +5s в БД и рассылает событие в `/user/queue/accounts`, не допуская повторных сетевых вызовов и авто-ретраев поверх `429`.
   * Для сетевых вызовов истории и `LoadChats` введён `Semaphore(1, true)` на аккаунт с минимальным интервалом `app.telegram.history-min-interval-ms` (`2000 мс`), для `DownloadFile` — `Semaphore(2, true)` и `500 мс`.
2. **Двухфазная ленивая история (`GetChatHistory`):**
   * На старте и в `POST /api/accounts/{id}/sync` для Telegram выполняется только ограниченный `LoadChats(50)` без выгрузки глубокой истории.
   * Подгрузка старых сообщений в `TelegramConnector.loadHistoryBefore` сначала обращается к локальному кешу TDLib (`onlyLocal = true`), и только при пустом ответе делает ровно один сетевой запрос (`onlyLocal = false`, `limit = 100`) без `while`-циклов. Флаг `history_fully_synced = true` ставится только при `0` сообщений в сетевом ответе.
   * Эндпоинт `POST /api/chats/{id}/history/load?limit=` через `HistorySyncService` обеспечивает single-flight защиту по `chatId` и единую ленивую подгрузку для Telegram, Mattermost (`before` cursor) и Email (IMAP `UID` cursor).
3. **Изоляция `connector/` (Capability Pattern) и `IngestionService`:**
   * Введены независимые от JPA модели `connector/model/` (`ConnectorAccountContext`, `ExternalChatDto`, `ExternalMessageDto`, `LoadHistoryCommand`, `HistoryPageResult`), порт `ActiveAccountProvider`, capability-интерфейсы (`MessageSender`, `HistoryLoader`, `PresenceSupport`, `AvatarSupport`, `AttachmentLoader`) и неблокирующий `ConnectorEventSink` поверх `sealed interface ConnectorEvent`.
   * Вся запись событий в PostgreSQL и отправка STOMP-уведомлений сосредоточена в `IngestionService` (батч-запись истории выполняется одной транзакцией без спама в `/user/queue/messages`).
   * Архитектурные границы зафиксированы в `ArchitectureRulesTest` (ArchUnit).

## Последствия

* Перезапуск бэкенда сохраняет активные `rate_limit_until` и курсоры истории в PostgreSQL.
* `GET`-эндпоинты чтения ленты работают строго с PostgreSQL; старая история догружается лениво по мере скролла пользователя.
* `connector/` полностью изолирован от `repo/`, `web/` и `jakarta.persistence`.
