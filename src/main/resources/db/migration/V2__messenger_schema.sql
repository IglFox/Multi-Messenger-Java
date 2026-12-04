-- 2. Подключённые внешние аккаунты (личные Telegram и почтовые ящики Email)
CREATE TABLE connected_accounts (
    id                    BIGSERIAL PRIMARY KEY,
    user_id               BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider              VARCHAR(20)  NOT NULL, -- TELEGRAM | MATTERMOST | EMAIL
    account_identifier    VARCHAR(150) NOT NULL, -- номер телефона / @username или email
    encrypted_credentials TEXT,                  -- зашифрованные AES-GCM параметры (IMAP/SMTP пароль и т.д.)
    session_path          VARCHAR(255),          -- путь к локальной сессии TDLib для Telegram
    status                VARCHAR(30)  NOT NULL DEFAULT 'PENDING',
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (user_id, provider, account_identifier)
);

-- 3. Объединённые чаты и почтовые треды
CREATE TABLE chats (
    id                   BIGSERIAL PRIMARY KEY,
    connected_account_id BIGINT       NOT NULL REFERENCES connected_accounts(id) ON DELETE CASCADE,
    external_chat_id     VARCHAR(255) NOT NULL,
    type                 VARCHAR(20)  NOT NULL, -- PRIVATE | GROUP | EMAIL_THREAD
    title                VARCHAR(255) NOT NULL,
    last_message_at      TIMESTAMPTZ,
    UNIQUE (connected_account_id, external_chat_id)
);

-- 4. Участники чатов / собеседники
CREATE TABLE chat_members (
    id               BIGSERIAL PRIMARY KEY,
    chat_id          BIGINT       NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
    external_user_id VARCHAR(255) NOT NULL,
    display_name     VARCHAR(150) NOT NULL,
    contact_handle   VARCHAR(150),
    UNIQUE (chat_id, external_user_id)
);

-- 5. Сообщения и письма
CREATE TABLE messages (
    id                  BIGSERIAL PRIMARY KEY,
    chat_id             BIGINT      NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
    sender_member_id    BIGINT      REFERENCES chat_members(id) ON DELETE SET NULL,
    external_message_id VARCHAR(255),
    subject             VARCHAR(255),           -- тема письма для EMAIL_THREAD
    body                TEXT,
    direction           VARCHAR(20) NOT NULL,   -- INCOMING | OUTGOING
    sent_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 6. Вложения к сообщениям
CREATE TABLE attachments (
    id           BIGSERIAL PRIMARY KEY,
    message_id   BIGINT       NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    file_name    VARCHAR(255) NOT NULL,
    mime_type    VARCHAR(120) NOT NULL,
    file_size    BIGINT       NOT NULL,
    storage_path VARCHAR(500) NOT NULL
);

CREATE INDEX idx_connected_accounts_user ON connected_accounts(user_id);
CREATE INDEX idx_chats_account_last_msg ON chats(connected_account_id, last_message_at DESC);
CREATE INDEX idx_messages_chat_sent_at ON messages(chat_id, sent_at DESC);
CREATE INDEX idx_attachments_message ON attachments(message_id);
