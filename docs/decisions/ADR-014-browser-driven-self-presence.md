# ADR-014: Управление собственным онлайн-статусом по активности вкладки и сосуществование с родными клиентами

* **Статус:** Принято и реализовано
* **Дата:** 2026-12-09
* **Связанные решения:** [ADR-004](./ADR-004-websocket-stomp-and-async-connectors.md), [ADR-010](./ADR-010-avatars-mutable-names-and-presence.md), [ADR-012](./ADR-012-tdlib-rate-limit-guard-and-lazy-history.md), [ADR-013](./ADR-013-clean-connector-base-and-capabilities.md)

## Контекст

До этого изменения агрегатор управлял только отображением статусов **собеседников** (`PresenceSupport` + `/user/queue/presence`), но не управлял собственным онлайн-статусом пользователя в подключённых мессенджерах:

1. **Telegram (TDLib):** клиент в `TelegramSessionManager` запускался с дефолтными настройками TDLib, где при активной серверной сессии аккаунт может отображаться «в сети» даже при закрытом браузере.
2. **Mattermost (REST + WS):** постоянное WebSocket-соединение `/api/v4/websocket` на бэкенде держит сессию живой, а при параллельном использовании родного клиента (телефон / десктоп) агрегатор не должен:
   * перетирать ручной статус, выставленный в родном приложении (например, `DND` или `AWAY`, когда на сервере Mattermost `manual == true`);
   * отправлять `PUT /status` со значением `away`/`offline` при уходе со вкладки в режиме `AUTO`, так как это выставляет на сервере Mattermost флаг `manual = true` и блокирует автоматический возврат в онлайн в родном клиенте.
3. **Фоновый поллинг:** 15-секундный опрос статусов собеседников в `MattermostConnector` не должен выполняться, когда у пользователя нет активных STOMP-сессий (вкладка закрыта).

## Решение

1. **Схема БД и DTO (`V7__self_presence.sql`):**
   * В `connected_accounts` добавлены `presence_mode` (`AUTO` | `MANUAL`, по умолчанию `AUTO`) и `self_presence` (`PresenceStatus`, по умолчанию `UNKNOWN`).
   * Поля `presenceMode` и `selfPresence` добавлены в `AccountDto` и пушатся в `/user/queue/accounts` через `RealtimeEventService.notifyAccountSelfPresence(...)`.

2. **SPI и события коннекторов:**
   * Добавлен capability-интерфейс `SelfPresenceUpdater` (`updateSelfPresence(account, status)` и `isServerManualStatus(accountId)`), зарегистрированный в `ConnectorRegistry` (`ConnectorCapability.SELF_PRESENCE_UPDATER`).
   * В `ConnectorEvent` добавлено событие `SelfPresenceChangedEvent(accountId, status, manual)`, обрабатываемое в `IngestionService.onSelfPresenceChanged(...)`.

3. **Раздельная политика для Telegram и Mattermost (`SelfPresenceService` + `WebSocketPresenceListener`):**
   * **Трекинг браузера:** фронтенд (`App.jsx`) отслеживает `visibilitychange`, `focus`/`blur` (переход в `IDLE` с задержкой 12 с) и `pagehide` (`OFFLINE` с `keepalive: true`), отправляя состояние в `POST /api/accounts/presence` (также доступно `@MessageMapping("/presence")`).
   * **STOMP-сессии:** `WebSocketPresenceListener` отслеживает `SessionConnectEvent` / `SessionDisconnectEvent`. При закрытии последней вкладки запускается 25-секундный grace period, после чего пользователь переводится в `OFFLINE`.
   * **Telegram (`TelegramSessionManager` / `TelegramConnector`):**
     * При `AuthorizationStateReady` явно отправляется `SetOption("online", false)`.
     * В `AUTO`: `ACTIVE` → `online = true`, `IDLE`/`OFFLINE` → `online = false`.
     * В `MANUAL` («Не показывать онлайн»): всегда `online = false`.
   * **Mattermost (`MattermostConnector`):**
     * При подключении WS выполняется `GET /api/v4/users/{me}/status` с сохранением `status` и `manual`; WS-событие `status_change` для собственного `user_id` синхронизирует состояние в `AccountRail`.
     * В `AUTO`: при `ACTIVE` вызывается `PUT /api/v4/users/{me}/status` (`online`) **только** если `isServerManualStatus == false` и текущий статус `AWAY`/`OFFLINE`/`UNKNOWN`; при `IDLE`/`OFFLINE` запросы не отправляются.
     * В `MANUAL`: поддерживаются `ONLINE`, `AWAY`, `DND`, `OFFLINE`.
     * В `pollActiveStatuses()` аккаунты без активной STOMP-сессии в `SimpUserRegistry` пропускаются.

4. **UI (`AccountRail.jsx`):**
   * На иконке аккаунта (Telegram / Mattermost) отображается цветовой индикатор текущего `selfPresence` и выпадающее меню для переключения режима (`AUTO` / ручные статусы).

## Альтернативы

* **Разрывать WebSocket Mattermost при закрытии вкладки:** отклонено, так как это остановит доставку входящих сообщений в реальном времени и потребует полного переподключения/догрузки при каждом переключении окна. Пока WS открыт на бэкенде, сервер Mattermost при отсутствии активности переведёт сессию в `away` (а не `offline`), что является ожидаемым ограничением протокола.
* **Единый `PUT /status = offline` при `IDLE`/`OFFLINE` для всех провайдеров:** отклонено, так как в Mattermost это устанавливает `manual = true` и ломает работу параллельного родного клиента.

## Последствия

* **Плюсы:** Telegram показывает онлайн строго при активной вкладке (или в родном клиенте) и не держит фейковый онлайн при запущенном бэкенде; Mattermost уважает ручные статусы (`DND`/`AWAY`), выставленные с телефона/десктопа, и не гоняет лишний поллинг при закрытом браузере.
* **Ограничения:** при активном WebSocket на бэкенде Mattermost автоматически переходит в `away` при бездействии, а не в `offline` (для честного `offline` доступен ручной переключатель в UI или в родном клиенте).
