# Схема базы данных (PostgreSQL 16 + Flyway)

Схема состоит из **6 таблиц** (требование ТЗ — не менее 5) и управляется миграциями Flyway:
- [V1__init.sql](../src/main/resources/db/migration/V1__init.sql) — таблица `users`.
- [V2__messenger_schema.sql](../src/main/resources/db/migration/V2__messenger_schema.sql) — таблицы `connected_accounts`, `chats`, `chat_members`, `messages`, `attachments` и индексы.
- [V3__constraints_and_indexes.sql](../src/main/resources/db/migration/V3__constraints_and_indexes.sql) — уникальный индекс `uq_messages_chat_external_id` для идемпотентности.
- [V4__message_replies.sql](../src/main/resources/db/migration/V4__message_replies.sql) — поля тредов и ответов (`reply_to_external_id`, `thread_root_external_id`, `reply_preview`).
- [V5__avatars_and_presence.sql](../src/main/resources/db/migration/V5__avatars_and_presence.sql) — локальные пути аватарок (`avatar_path`) и статусы присутствия (`presence_status`, `last_seen_at`).
- [V6__sync_state_and_rate_limits.sql](../src/main/resources/db/migration/V6__sync_state_and_rate_limits.sql) — персистентный таймер ограничений провайдера (`rate_limit_until`, `rate_limit_reason`) и курсоры ленивой синхронизации истории (`history_sync_cursor`, `history_fully_synced`, `last_synced_at`).
- [V7__self_presence.sql](../src/main/resources/db/migration/V7__self_presence.sql) — режим и текущий собственный онлайн-статус аккаунта (`presence_mode`, `self_presence`).
- [V8__message_lifecycle_and_read_state.sql](../src/main/resources/db/migration/V8__message_lifecycle_and_read_state.sql) — редактирование и soft-delete сообщений (`edited_at`, `deleted_at`), а также watermarks прочтения и счётчик непрочитанных на чатах (`last_read_outbox_external_id`, `last_read_inbox_external_id`, `unread_count`).

## Таблицы и связи

1. **`users`** — пользователи агрегатора (`id`, `username` UNIQUE, `email` UNIQUE, `password_hash` BCrypt, `created_at`).
2. **`connected_accounts`** (`user_id` → `users.id`, `ON DELETE CASCADE`) — подключённые внешние аккаунты:
   - `provider`: `TELEGRAM` | `MATTERMOST` | `EMAIL`
   - `account_identifier`: телефон/`@username`, URL сервера или email
   - `encrypted_credentials`: зашифрованные AES-256-GCM токены/пароли приложений
   - `session_path`: путь к локальной сессии TDLib
   - `status`: `PENDING`, `WAIT_CODE`, `WAIT_PASSWORD`, `ACTIVE`, `ERROR`, `DISCONNECTED`
   - `rate_limit_until`, `rate_limit_reason`: персистентная пауза при получении `429` (`FLOOD_WAIT`) от провайдера
   - `presence_mode`: `AUTO` | `MANUAL` (режим управления собственным онлайн-статусом)
   - `self_presence`: `ONLINE` | `OFFLINE` | `AWAY` | `DND` | `RECENTLY` | `UNKNOWN` (текущий собственный статус в провайдере)
   - Уникальный ключ: `(user_id, provider, account_identifier)`.
3. **`chats`** (`connected_account_id` → `connected_accounts.id`, `ON DELETE CASCADE`) — единые чаты, каналы и почтовые треды:
   - `external_chat_id`, `type` (`PRIVATE` | `GROUP` | `EMAIL_THREAD`), `title`, `last_message_at`, `avatar_path`, `presence_status` (`ONLINE` | `OFFLINE` | `AWAY` | `DND` | `RECENTLY` | `UNKNOWN`), `last_seen_at`, `history_sync_cursor`, `history_fully_synced`, `last_synced_at`, `last_read_outbox_external_id`, `last_read_inbox_external_id`, `unread_count`.
   - Уникальный ключ: `(connected_account_id, external_chat_id)`.
4. **`chat_members`** (`chat_id` → `chats.id`, `ON DELETE CASCADE`) — участники и собеседники (`external_user_id`, `display_name`, `contact_handle`, `avatar_path`).
5. **`messages`** (`chat_id` → `chats.id`, `sender_member_id` → `chat_members.id`) — сообщения и письма (`external_message_id`, `reply_to_external_id`, `thread_root_external_id`, `reply_preview`, `subject`, `body`, `direction`: `INCOMING`/`OUTGOING`, `sent_at`, `edited_at`, `deleted_at`).
6. **`attachments`** (`message_id` → `messages.id`, `ON DELETE CASCADE`) — метаданные вложений (`file_name`, `mime_type`, `file_size`, `storage_path`).
