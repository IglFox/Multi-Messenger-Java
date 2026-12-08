# ADR-013: Чистая база слоя коннекторов (`ConnectorCapabilities`, полиморфные сервисы и устранение утечек провайдеров)

* **Статус:** Принято (реализовано в части базового SPI и декуплинга сервисов; серверный поиск — в бэклоге)
* **Дата:** 2026-12-08
* **Связанные решения:** [ADR-009](./ADR-009-connector-spi-unification-and-ssrf-guard.md), [ADR-012](./ADR-012-tdlib-rate-limit-guard-and-lazy-history.md)

## Контекст

После выделения SPI `MessengerConnector` ([ADR-009](./ADR-009-connector-spi-unification-and-ssrf-guard.md)) в сервисном слое и репозиториях сохранялись утечки деталей конкретных провайдеров (в первую очередь Telegram / TDLib):

1. `AccountService` содержал `@Value("${app.telegram.sessions-dir}")` и вручную формировал путь к директории сессии.
2. `ChatService`, `MessageService` и `ChatRepository` содержали захардкоженные проверки `"Telegram #"` (включая `findAllByConnectedAccountIdAndTitleStartingWith` и `healPlaceholderChatTitles`).
3. Сервисы (`AccountService`, `ChatService`) опирались на разрозненные булевы флаги вместо единого описания возможностей коннектора.
4. Требовалось чётко разделить чистое чтение/запись PostgreSQL (`MessageService`, `FileService`) и оркестрацию внешних провайдеров через `ConnectorRegistry`, чтобы каждый новый коннектор (Telegram, Mattermost, Email) подключался исключительно как `@Component`-реализация `MessengerConnector` без правки сервисов, контроллеров и репозиториев.

## Решение

Зафиксирована архитектура чистой базы коннекторов (план ветки `test-rebuild-connectors`):

1. **Декларативные возможности `ConnectorCapabilities` (`connector/`):**
   * Введён неизменяемый `record ConnectorCapabilities` с фабричным методом `pollingDefault()`.
   * Базовый набор флагов описывает поведение оркестрации без привязки к провайдеру: `requiresSessionDir`, `supportsInitialBatchFetch`, `supportsBackgroundBackfill`, `supportsLiveUpdates` (в плановом расширении для удалённого поиска также предусмотрен `supportsServerSearch`).
   * В `MessengerConnector` добавлены:
     * `default ConnectorCapabilities capabilities()` (по умолчанию `ConnectorCapabilities.pollingDefault()`);
     * `default String prepareSessionPath(Long userId, Long accountId)` — коннектор сам определяет необходимость и путь хранения сессии вместо хардкода в `AccountService`;
     * `default boolean isPlaceholderTitle(String title)` — коннектор сам определяет, является ли заголовок чата или имя отправителя временной заглушкой.

2. **Декуплинг сервисов и репозиториев (`service/`, `repo/`):**
   * `AccountService`: удалён `@Value("${app.telegram.sessions-dir}")` и поле `sessionsRoot`; в `connectAccount` путь сессии запрашивается полиморфно через `connector.prepareSessionPath(userId, persisted.getId())`.
   * `ChatService`: удалён хардкод `"Telegram #"` в `healPlaceholderChatTitles` — пустые заголовки и `connector.isPlaceholderTitle(title)` разрешаются через `connector.resolveChatTitle(...)`; фоновый бэкфилл в `syncAccountChats` запускается только при `connector.capabilities().supportsBackgroundBackfill()`.
   * `MessageService` / `IngestionService`: удалены все прямые проверки `startsWith("Telegram #")`, проверка заглушек делегируется в `connector.isPlaceholderTitle(...)`; методы чтения ленты и поиска в БД (`getChatMessages`, `search`) остаются чистыми `@Transactional(readOnly = true)` запросами к PostgreSQL.
   * `ChatRepository`: удалён провайдер-специфичный метод `findAllByConnectedAccountIdAndTitleStartingWith`.

3. **Дальнейшее развитие (подгрузка истории и серверный поиск):**
   * Полиморфная подгрузка старой истории (`loadOlderMessages`) реализована в связке с capability-интерфейсом `HistoryLoader` и сервисом `HistorySyncService` ([ADR-012](./ADR-012-tdlib-rate-limit-guard-and-lazy-history.md)).
   * Серверный поиск сообщений (`supportsServerSearch` в `ConnectorCapabilities`, `searchMessages(...)` в `MessengerConnector` / отдельном capability-интерфейсе и `searchRemoteMessages(...)` в `ChatService`) остаётся опциональным расширением контракта и на текущем этапе не включён в `MessengerConnector`.

## Последствия

* **Границы слоёв:** в `service/`, `repo/` и `web/` отсутствуют прямые ссылки на реализации `Telegram`, `tdlib`, `Mattermost` или `Email`/`IMAP` (за исключением нейтрального `enum ProviderType` и тестов).
* **Расширяемость:** подключение или пересборка коннектора сводится к реализации `MessengerConnector` (и нужных интерфейсов из `connector/capability/`) с аннотацией `@Component` без модификации `AccountService`, `ChatService`, `MessageService` и `ChatRepository`.
* **Верификация:** соблюдение границ проверяется через `AccountServiceTest`, `ChatServiceTest`, `MessageServiceTest`, `ArchitectureRulesTest` и поиск по коду пакетов `service/`, `repo/`, `web/` (прогон `mvn test`).
