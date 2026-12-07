# ADR-009: Унификация SPI коннекторов, `ConnectorStartupListener` и защита от SSRF/CORS

## Status
Accepted

## Date
2026-12-07

## Context
По мере развития интеграций (`Telegram`, `Mattermost`, `Email`) проявились три проблемы:
1. `AccountService` и `AccountController` содержали провайдер-специфичные методы и эндпоинты (`/telegram/start`, `/telegram/{id}/code`, `/mattermost`, `/email`), нарушая изоляцию через `ConnectorRegistry` (см. также [ADR-006](./ADR-006-db-idempotency-tx-isolation-and-storage.md)).
2. `TelegramConnector` совмещал управление нативной библиотекой TDLib, 2FA-состояниями и маппинг сообщений в одном классе, а активные сессии не восстанавливались автоматически при рестарте.
3. `MattermostConnector` не валидировал `serverUrl` (риск SSRF), `WebSocketConfig` принимал подключения с `allowedOriginPatterns("*")`, а при локальной разработке требовался доступ к локальному серверу Mattermost (`localhost` / LAN).

## Decision
1. **Унифицированный SPI и REST API аккаунтов:**
   - В `MessengerConnector` добавлены методы жизненного цикла (`initialStatus()`, `requiresSessionDir()`, `startSession()`, `submitAuthStep()`, `restoreActiveSession()`, `disconnect()`).
   - `AccountController` переведён на единые эндпоинты `POST /api/accounts/{provider}/connect` и `POST /api/accounts/{id}/auth-step`; `AccountService` работает исключительно через `ConnectorRegistry` (`connectAccount`, `submitAuthStep`).
2. **Структура пакетов и автовосстановление:**
   - Реализации разнесены по подпакетам `connector/telegram/` (`TelegramConnector`, `TelegramSessionManager`, `TelegramMapper`), `connector/mattermost/` и `connector/email/`.
   - `ConnectorStartupListener` на `ApplicationReadyEvent` восстанавливает `AccountStatus.ACTIVE` сессии на виртуальных потоках с ограничением параллелизма (`Semaphore(4)`).
3. **Защита от SSRF и ограничение CORS/Origin для WebSocket:**
   - Выделен общий `@Component` [ConnectorNetworkGuard](../../src/main/java/ru/net/messenger/connector/ConnectorNetworkGuard.java) для `MattermostConnector` и `EmailConnector`.
   - Параметр `app.security.allow-private-hosts` по умолчанию `false` (в `application-dev.yml` — `true` для локального Mattermost), при этом `link-local` (`169.254.0.0/16`), `multicast` и `0.0.0.0/8` блокируются всегда.
   - `WebSocketConfig` использует `app.cors.allowed-origins` вместо wildcard `*`.

## Alternatives Considered

### Сохранить отдельные эндпоинты `/telegram/*`, `/mattermost`, `/email`
- Плюсы: явные DTO для каждого провайдера.
- Минусы: добавление нового мессенджера требует правки контроллера, сервиса и новых DTO.
- Отклонено в пользу единого контракта `MessengerConnector`.

### Безусловная блокировка всех приватных IP без dev-флага
- Плюсы: максимальная строгость во всех окружениях.
- Минусы: блокирует локальный Mattermost (`localhost` / Docker / LAN) при разработке и демонстрации.
- Отклонено в пользу конфигурации `app.security.allow-private-hosts` (`false` в prod, `true` в `dev`).

## Consequences
- Добавление нового провайдера не требует изменений в `AccountController` и `AccountService`.
- Внешние HTTP/WS и IMAP/SMTP вызовы проходят единую проверку в `ConnectorNetworkGuard`; в `prod` приватные/loopback-адреса заблокированы, в `dev` локальный Mattermost работает.
- Уточняет [ADR-006](./ADR-006-db-idempotency-tx-isolation-and-storage.md) в части методов `AccountService` (`connectMattermost`/`connectEmail`/`startTelegram` заменены на `connectAccount`/`submitAuthStep`).
