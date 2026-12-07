# ADR-006: Изоляция сетевого I/O от транзакций БД, идемпотентность сообщений и хранение вложений

## Status
Accepted

## Date
2026-12-04

## Context
По результатам аудита кода и документации ([2026-12-04_DRIFT_REPORT.md](../reports/2026-12-04_DRIFT_REPORT.md), [consolidated_review_report.md](../reports/consolidated_review_report.md)) выявлены следующие риски и пробелы:
1. `@Transactional` в `MessageService.sendMessage()` удерживал соединение HikariCP открытым на время сетевых вызовов к Telegram/Mattermost/SMTP.
2. Проверка дублей входящих сообщений только в Java (`findByChatIdAndExternalMessageId`) уязвима к гонкам при параллельных обновлениях.
3. Отсутствовали `EmailConnector`, загрузка/скачивание вложений (`attachments`) и проверка IMAP при подключении почты.

## Decision
1. **Вынос сетевого I/O за пределы транзакций:** в `MessageService`, `AccountService` (`connectMattermost`, `connectEmail`, `startTelegram`, `deleteAccount`) и `ChatService` (`syncAccountChats`) чтение контекста и сохранение результата переведены на короткие программные транзакции через `TransactionTemplate`; внешние вызовы (`sendMessage`, `verifyConnection`, `startLogin`, `disconnect`, `syncChats`, `fetchMessages`) выполняются без открытой транзакции БД (с компенсационным удалением записи при ошибке подключения). При синхронизации истории сообщения сортируются по `sentAt` по возрастанию, а участники (`ChatMember`) создаются в отдельной транзакции.
2. **Идемпотентность на уровне PostgreSQL:** в миграции [V3__constraints_and_indexes.sql](../../src/main/resources/db/migration/V3__constraints_and_indexes.sql) добавлен частичный уникальный индекс `uq_messages_chat_external_id` на `(chat_id, external_message_id) WHERE external_message_id IS NOT NULL`.
3. **Вложения и Email:** реализованы `FileService` / `FileController` (хранение в `./uploads` с UUID-именами, ограничение 10 МБ, проверка владельца по `userId`) и `EmailConnector` (`jakarta.mail` IMAP/SMTP с проверкой соединения в `AccountService.connectEmail`).

## Alternatives Considered

### Хранение вложений в S3 / MinIO или в PostgreSQL (`bytea`)
- Плюсы S3/MinIO: масштабируемость; `bytea`: не нужны файлы на диске.
- Минусы: MinIO усложняет локальный запуск, а `bytea` раздувает БД.
- Отклонено: локальный диск (`./uploads`) + метаданные в таблице `attachments` — оптимальный баланс для курсового проекта.

## Consequences
- Исчерпание пула HikariCP при медленных ответах внешних мессенджеров исключено.
- Повторные события от TDLib/Mattermost/IMAP не создают дублей в таблице `messages`.

> **Update (2026-12-07):** Провайдер-специфичные методы `AccountService` (`connectMattermost`, `connectEmail`, `startTelegram`) унифицированы в `connectAccount` / `submitAuthStep` — см. [ADR-009](./ADR-009-connector-spi-unification-and-ssrf-guard.md).
