# db/migration

## Overview
Versioned PostgreSQL Flyway migration scripts (`V1` through `V8`) defining the relational schema, foreign-key cascades, uniqueness constraints, and query indexes for the multi-messenger domain.

## Interface
- `V1__init.sql`: Creates table `users` (`id BIGSERIAL PRIMARY KEY`, `username VARCHAR(50) NOT NULL UNIQUE`, `email VARCHAR(120) NOT NULL UNIQUE`, `password_hash VARCHAR(255) NOT NULL`, `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`).
- `V2__messenger_schema.sql`:
  - Creates table `connected_accounts` (`id BIGSERIAL PRIMARY KEY`, `user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE`, `provider VARCHAR(20) NOT NULL`, `account_identifier VARCHAR(150) NOT NULL`, `encrypted_credentials TEXT`, `session_path VARCHAR(255)`, `status VARCHAR(30) NOT NULL DEFAULT 'PENDING'`, `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`, `UNIQUE (user_id, provider, account_identifier)`).
  - Creates table `chats` (`id BIGSERIAL PRIMARY KEY`, `connected_account_id BIGINT NOT NULL REFERENCES connected_accounts(id) ON DELETE CASCADE`, `external_chat_id VARCHAR(255) NOT NULL`, `type VARCHAR(20) NOT NULL`, `title VARCHAR(255) NOT NULL`, `last_message_at TIMESTAMPTZ`, `UNIQUE (connected_account_id, external_chat_id)`).
  - Creates table `chat_members` (`id BIGSERIAL PRIMARY KEY`, `chat_id BIGINT NOT NULL REFERENCES chats(id) ON DELETE CASCADE`, `external_user_id VARCHAR(255) NOT NULL`, `display_name VARCHAR(150) NOT NULL`, `contact_handle VARCHAR(150)`, `UNIQUE (chat_id, external_user_id)`).
  - Creates table `messages` (`id BIGSERIAL PRIMARY KEY`, `chat_id BIGINT NOT NULL REFERENCES chats(id) ON DELETE CASCADE`, `sender_member_id BIGINT REFERENCES chat_members(id) ON DELETE SET NULL`, `external_message_id VARCHAR(255)`, `subject VARCHAR(255)`, `body TEXT`, `direction VARCHAR(20) NOT NULL`, `sent_at TIMESTAMPTZ NOT NULL DEFAULT now()`).
  - Creates table `attachments` (`id BIGSERIAL PRIMARY KEY`, `message_id BIGINT NOT NULL REFERENCES messages(id) ON DELETE CASCADE`, `file_name VARCHAR(255) NOT NULL`, `mime_type VARCHAR(120) NOT NULL`, `file_size BIGINT NOT NULL`, `storage_path VARCHAR(500) NOT NULL`).
  - Creates indexes: `idx_connected_accounts_user` on `connected_accounts(user_id)`, `idx_chats_account_last_msg` on `chats(connected_account_id, last_message_at DESC)`, `idx_messages_chat_sent_at` on `messages(chat_id, sent_at DESC)`, `idx_attachments_message` on `attachments(message_id)`.
- `V3__constraints_and_indexes.sql`: Creates partial unique index `uq_messages_chat_external_id` on `messages(chat_id, external_message_id) WHERE external_message_id IS NOT NULL`.
- `V4__message_replies.sql`: Alters `messages` to add `reply_to_external_id VARCHAR(255)`, `thread_root_external_id VARCHAR(255)`, and `reply_preview VARCHAR(255)`.
- `V5__avatars_and_presence.sql`: Alters `chats` to add `avatar_path VARCHAR(500)`, `presence_status VARCHAR(20)`, `last_seen_at TIMESTAMPTZ`, and alters `chat_members` to add `avatar_path VARCHAR(500)`.
- `V6__sync_state_and_rate_limits.sql`: Alters `connected_accounts` to add `rate_limit_until TIMESTAMPTZ`, `rate_limit_reason VARCHAR(255)`; alters `chats` to add `history_sync_cursor VARCHAR(255)`, `history_fully_synced BOOLEAN NOT NULL DEFAULT FALSE`, `last_synced_at TIMESTAMPTZ` and index `idx_chats_account_sync_state`.
- `V7__self_presence.sql`: Alters `connected_accounts` to add `presence_mode VARCHAR(16) NOT NULL DEFAULT 'AUTO'` and `self_presence VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN'`.
- `V8__message_lifecycle_and_read_state.sql`: Alters `messages` to add `edited_at TIMESTAMPTZ NULL`, `deleted_at TIMESTAMPTZ NULL`; alters `chats` to add `last_read_outbox_external_id VARCHAR(255) NULL`, `last_read_inbox_external_id VARCHAR(255) NULL`, `unread_count INT NOT NULL DEFAULT 0`.

## Invariants
- Flyway migrations are append-only: existing `V1`–`V8` files must not be modified after application; schema changes require a new `V9__...` migration.
- Deleting a `users`, `connected_accounts`, `chats`, or `messages` row cascades to dependent child rows (`ON DELETE CASCADE`), while deleting a `chat_members` row sets `messages.sender_member_id` to `NULL` (`ON DELETE SET NULL`).
- Partial unique index `uq_messages_chat_external_id` prevents duplicate ingestion of messages with the same `(chat_id, external_message_id)` when `external_message_id` is non-null.
- Schema definitions must stay aligned with JPA `@Entity` models because `spring.jpa.hibernate.ddl-auto` is set to `validate`.

## Side Effects
- Executes PostgreSQL DDL (`CREATE TABLE`, `CREATE INDEX`, `CREATE UNIQUE INDEX`, `ALTER TABLE`) against the configured datasource during Flyway startup migration.

## Verification
- Run: `mvn test`
