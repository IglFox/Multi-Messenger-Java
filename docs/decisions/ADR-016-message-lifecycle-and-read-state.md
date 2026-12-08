# ADR-016: Жизненный цикл сообщений (редактирование, удаление) и статусы прочтения по capability-модели

* **Статус:** Принято и реализовано
* **Дата:** 2026-12-09
* **Связанные решения:** [ADR-006](./ADR-006-db-idempotency-tx-isolation-and-storage.md), [ADR-007](./ADR-007-unified-threads-and-replies.md), [ADR-012](./ADR-012-tdlib-rate-limit-guard-and-lazy-history.md), [ADR-013](./ADR-013-clean-connector-base-and-capabilities.md)

## Контекст

Протоколы Telegram (TDLib), Mattermost (REST v4 + WS) и Email (IMAP / SMTP) принципиально несимметричны в операциях над уже отправленными сообщениями и в семантике прочтения:

1. **Редактирование:** поддерживается в Telegram (`EditMessageText` / `EditMessageCaption`, обычно в пределах 48 ч) и Mattermost (`PUT /api/v4/posts/{id}/patch`), но невозможно для отправленных писем Email.
2. **Удаление:** Telegram поддерживает удаление «у себя» и «у всех» (`revoke = true`), Mattermost — удаление поста на сервере (`DELETE /api/v4/posts/{id}`), Email — только удаление из локального/серверного ящика (`IMAP \Deleted + EXPUNGE`) без отзыва у получателя.
3. **Read receipts («две галочки»):** надёжно существуют только в Telegram (`lastReadOutboxMessageId` / `UpdateChatReadOutbox`). В стандартном API Mattermost и Email нет механизма подтверждения прочтения исходящих сообщений собеседником; попытка эмулировать «две галочки» приводит к фейковым статусам.
4. **Технические ловушки:**
   * Хранение флага `is_read` в каждой строке `messages` вызывает массовые `UPDATE` при каждом `UpdateChatReadOutbox`; лексикографическое сравнение строковых `external_message_id` ломается на числовых ID Telegram (`"9" > "10"`).
   * TDLib шлёт `UpdateDeleteMessages` с `fromCache = true` при вытеснении сообщений из локального кэша — без фильтрации `isPermanent && !fromCache` бэкенд удалял бы историю из PostgreSQL.
   * Жёсткий `DELETE` корневого сообщения треда ломает `ThreadPanel` и оставляет «сиротские» файлы в `./uploads` из-за `ON DELETE CASCADE` в `attachments`.
   * Бесконтрольный вызов `TdApi.ViewMessages` провоцирует `429 FLOOD_WAIT` в TDLib.

## Решение

1. **Миграция БД (`V8__message_lifecycle_and_read_state.sql`):**
   * В `messages` добавлены `edited_at TIMESTAMPTZ NULL` и `deleted_at TIMESTAMPTZ NULL` (soft-delete).
   * В `chats` добавлены watermark-поля `last_read_outbox_external_id`, `last_read_inbox_external_id` (`VARCHAR(255)`) и `unread_count` (`INT NOT NULL DEFAULT 0`).

2. **Capability-интерфейсы и проброс флагов на фронтенд:**
   * В `connector/capability/` добавлены `MessageEditor`, `MessageDeleter` (`supportsRevokeForEveryone()`), `ReadStateUpdater` (`supportsOutgoingReadReceipts()`), зарегистрированные в `ConnectorRegistry`.
   * Флаги `supportsEdit`, `supportsDelete`, `supportsRevokeForEveryone`, `supportsOutgoingReadReceipts` отдаются в `AccountDto` и `ChatDto`, чтобы UI не хардкодил проверки провайдера.
   * `TelegramConnector` реализует все три capability; `MattermostConnector` — все три, но `supportsOutgoingReadReceipts() == false`; `EmailConnector` — `MessageDeleter` (`supportsRevokeForEveryone() == false`) и `ReadStateUpdater` (`supportsOutgoingReadReceipts() == false`, ставит IMAP `\Seen`).

3. **Безопасный конвейер изменений и real-time (`IngestionService`, `MessageService`, `ChatService`):**
   * Вызов внешнего коннектора выполняется **строго вне транзакции БД** до записи в PostgreSQL, чтобы при ошибке внешнего API (например, `MESSAGE_EDIT_TIME_EXPIRED`) база не расходилась с реальностью.
   * При удалении сообщения (через REST или входящее событие `MessageDeletedEvent`) сначала собираются пути вложений, удаляются записи `attachments`, сообщение помечается `deleted_at` с очисткой `body`/`subject`, а физические файлы удаляются через `FileService.deleteFilesQuietly(...)` вне транзакции.
   * В `TelegramSessionManager` обрабатываются `UpdateMessageContent`, `UpdateDeleteMessages` (только при `isPermanent && !fromCache`), `UpdateChatReadOutbox` и `UpdateChatReadInbox`; в `TelegramConnector.syncChats` также синхронизируются начальные `lastReadOutboxMessageId`, `lastReadInboxMessageId` и `unreadCount`.
   * В `MattermostConnector` обрабатываются WS-события `post_edited`, `post_deleted`, `channel_viewed`.
   * REST API: `PATCH /api/messages/{id}`, `DELETE /api/messages/{id}?forEveryone=true|false`, `POST /api/chats/{id}/read`.
   * STOMP: правки и удаления пушатся в `/user/queue/messages` (как обновлённый `MessageDto`), изменения прочтения/счётчика непрочитанных — в `/user/queue/chats`.

4. **Правила UI (`App.jsx`, `MessageList.jsx`, `ChatSidebar.jsx`):**
   * «Две галочки» (`CheckCheck`) отображаются только при `supportsOutgoingReadReceipts === true` и числовом сравнении `BigInt(externalMessageId) <= BigInt(lastReadOutboxExternalId)`; для Mattermost и Email показывается одна галочка.
   * Удалённые сообщения скрываются в основной ленте, если у них нет ответов в треде, и отображаются плейсхолдером «Сообщение удалено», если они являются корнем треда.
   * `POST /api/chats/{id}/read` отправляется с debounce 1.5 с только при одновременно открытом чате, видимой вкладке (`document.visibilityState === 'visible'`) и наличии непрочитанных сообщений (или более нового входящего ID относительно `lastReadInboxExternalId`).

## Альтернативы

* **Хранить `is_read` на каждой строке `messages`:** отклонено из-за блокировок и массовых `UPDATE` при чтении длинной переписки в Telegram.
* **Жёсткий `DELETE` сообщений:** отклонено из-за потери корня тредов в `ThreadPanel` и накопления «сиротских» файлов в `./uploads`.

## Последствия

* **Плюсы:** честное отображение возможностей и статусов прочтения для каждого протокола без фейковых «двух галочек», защита от потери истории из-за кэша TDLib, синхронизация прочтения с родными клиентами Telegram и Mattermost.
* **Ограничения:** для Mattermost и Email статус «прочитано собеседником» принципиально недоступен на уровне протокола; для старых писем/постов без `externalMessageId` редактирование и отзыв недоступны.
