# BPMN 2.0 диаграммы бизнес-процессов

В папке `docs/bpmn/` собраны схемы ключевых бизнес-процессов системы «Мультимессенджер-агрегатор» с разделением на пулы/дорожки (swimlanes) в формате PlantUML (`.puml`):

1. [account-connection.puml](./account-connection.puml) — **Подключение и аутентификация внешних аккаунтов** (`UC-3` Telegram TDLib, `UC-4` Mattermost REST+WS, `UC-5` Email IMAP/SMTP).
2. [message-send-receive-sync.puml](./message-send-receive-sync.puml) — **Отправка, приём в реальном времени, вложения и синхронизация** (`UC-7`, `UC-9`, `UC-10`).
3. [cross-channel-forward.puml](./cross-channel-forward.puml) — **Межканальная пересылка сообщений** (`UC-11` Telegram ↔ Mattermost ↔ Email).

Все схемы отражают архитектурные инварианты из [ADR-004](../decisions/ADR-004-websocket-stomp-and-async-connectors.md) и [ADR-006](../decisions/ADR-006-db-idempotency-tx-isolation-and-storage.md): изоляцию сетевого и файлового I/O от транзакций БД, шифрование учётных данных AES-256-GCM и доставку событий через STOMP.
