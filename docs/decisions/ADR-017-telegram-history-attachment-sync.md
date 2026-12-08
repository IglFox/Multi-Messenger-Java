# ADR-017: Последовательная загрузка вложений Telegram при синхронизации истории

* **Статус:** Принято и реализовано
* **Дата:** 2026-12-09
* **Связанные решения:** [ADR-006](./ADR-006-db-idempotency-tx-isolation-and-storage.md), [ADR-012](./ADR-012-tdlib-rate-limit-guard-and-lazy-history.md)

## Контекст

1. При получении real-time сообщений (`TelegramConnector.handleIncomingMessage`) медиафайлы и голосовые сообщения (`MessageDocument`, `MessagePhoto`, `MessageVideo`, `MessageAudio`, `MessageVoiceNote`) скачивались через `TdApi.DownloadFile` и сохранялись в `./uploads` через `IngestionService`.
2. При синхронизации истории (`fetchMessagesForChats` и `loadHistoryBefore`) метод `TelegramConnector.mapMessages` передавал в `ExternalMessageDto` только текст/подпись (`extracted.text()`), а сам файл игнорировался. Дополнительно `IngestionService.ingestHistoryBatch` не обрабатывал поле `ExternalMessageDto.attachments()`.
3. В результате голосовые и медиа-сообщения без подписи из истории сохранялись в PostgreSQL с пустым телом и без вложений (отображались в UI как пустые пузыри только со временем).
4. Параллельная массовая загрузка файлов из батча истории (до 100 сообщений за страницу) провоцировала бы `429 Too Many Requests` / `FLOOD_WAIT` в TDLib.

## Решение

1. **Единый последовательный загрузчик в `TelegramConnector` (`downloadAttachment`):**
   * В `TelegramConnector` выделен общий метод `downloadAttachment(accountId, client, file, messageId)`, используемый как в `mapMessages` (для `fetchMessagesForChats` и `loadHistoryPageWithClient`), так и в `handleIncomingMessage`.
   * Если файл уже полностью скачан в локальном кэше TDLib (`file.local.isDownloadingCompleted && !file.local.path.isBlank()`), путь возвращается сразу без сетевого запроса и без расхода лимитов.
   * Файлы с известным размером свыше `10 МБ` (`MAX_ATTACHMENT_BYTES`) пропускаются до обращения к TDLib, согласованно с ограничением `FileService`.
   * Остальные файлы в батче истории скачиваются **последовательно** в основном цикле `mapMessages` (без распараллеливания) через `TelegramRateLimitGuard.acquireDownloadPermit(accountId)` (минимальный интервал `500 мс`, `Semaphore(2, true)`). Ошибки `429`/таймаута фиксируются в `TelegramRateLimitGuard` и пропускают только вложение, не срывая сохранение самого сообщения.
   * В `TelegramMapper` добавлена перегрузка `toExternalMessage(client, tdMsg, extracted, List<ExternalAttachmentDto> attachments)`.

2. **Сохранение вложений истории в `IngestionService` вне транзакции БД:**
   * `IngestionService.ingestHistoryBatch` и `ingestHistoryPerMessageFallback` сохраняют сообщения внутри `TransactionTemplate`, а затем **после завершения транзакции** вызывают `fileService.storeLocalAttachment(...)` для каждого `ExternalAttachmentDto` и дополняют возвращаемые `MessageDto`.
   * Это сохраняет инвариант изоляции дискового/сетевого I/O от транзакций PostgreSQL ([ADR-006](./ADR-006-db-idempotency-tx-isolation-and-storage.md)).

## Альтернативы

* **Параллельная загрузка вложений батча на виртуальных потоках:** отклонена из-за высокого риска `FLOOD_WAIT` и исчерпания лимитов TDLib.
* **Ленивая докачка вложений по клику пользователя:** отложена как возможное будущее расширение для старых сообщений, уже попавших в БД без вложений.
* **Поддержка `MessageSticker`, `MessageVideoNote`, `MessageAnimation`:** вынесена за рамки данного изменения.

## Последствия

* Голосовые сообщения, фото, видео, аудио и документы из подгружаемых страниц истории Telegram отображаются в UI наравне с real-time сообщениями.
* Уже сохранённые ранее в PostgreSQL пустые сообщения не перезаписываются автоматически из-за идемпотентности по `(chat_id, external_message_id)`.
* Инварианты `TelegramRateLimitGuard` и `TransactionTemplate` полностью соблюдены.
