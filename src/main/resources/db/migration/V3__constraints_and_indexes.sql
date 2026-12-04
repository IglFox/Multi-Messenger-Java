-- Предотвращение дублей сообщений при параллельном приёме из фоновых коннекторов
CREATE UNIQUE INDEX uq_messages_chat_external_id
    ON messages(chat_id, external_message_id)
    WHERE external_message_id IS NOT NULL;
