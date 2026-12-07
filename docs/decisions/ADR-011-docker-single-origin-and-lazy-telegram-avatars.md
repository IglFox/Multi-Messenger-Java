# ADR-011: Multi-stage Docker-сборка, Single-Origin SPA и ленивая фоновая синхронизация аватарок Telegram

## Status
Accepted

## Date
2026-12-08

## Context
При переходе от локального запуска к контейнеризации в Docker выявились три архитектурные проблемы:
1. **Сборка и раздача фронтенда + нативный TDLib:** при запуске в Linux-контейнере жёстко зафиксированный в `pom.xml` классификатор `windows_amd64` для `tdlight-natives` несовместим с Linux, а раздельная раздача SPA и API усложняет деплой.
2. **Конфигурация секретов и томов TDLib на Windows:** дефолтные заглушки `JWT_SECRET` / `APP_ENCRYPTION_KEY` в `docker-compose.yml` небезопасны, а bind-mount `./tdlib-sessions:/app/tdlib-sessions` поверх Windows NTFS (WSL2 9p) ломает атомарные POSIX `rename`/`stat` в `Binlog.cpp` TDLib.
3. **Эскалация `FLOOD_WAIT` при синхронизации чатов Telegram:** в `TelegramConnector.syncChats` аватарки скачивались синхронно в цикле. При `FLOOD_WAIT_60` TDLib (`NetQueryDelayer`) удерживает запрос 60 секунд, клиентский `get(5, TimeUnit.SECONDS)` в `TelegramMapper.downloadAvatar` падал по `TimeoutException` (не распознанному как rate-limit), цикл продолжал слать `DownloadFile` для всех оставшихся чатов и разгонял ограничение до `FLOOD_WAIT_9956`.

## Decision
1. **Multi-stage `Dockerfile` и Single-Origin SPA:**
   - Stage 1 (`node:22-alpine`): собирает `frontend/dist`.
   - Stage 2 (`maven:3.9-eclipse-temurin-21`): копирует `frontend/dist` в `src/main/resources/static` и собирает fat JAR с параметром `-Dtdlight.classifier=${TDLIGHT_CLASSIFIER}` (в `pom.xml` вынесено в `${tdlight.classifier}`, по умолчанию для Docker — `linux_amd64_gnu_ssl3`).
   - Stage 3 (`eclipse-temurin:21-jre` на glibc): запускает `/app/app.jar` под непривилегированным пользователем `appuser` с `HEALTHCHECK` на `/api/health`.
   - `SecurityConfig` разрешает анонимный доступ к статике SPA (`/`, `/index.html`, `/assets/**`).
2. **Секреты через `.env` и named volumes:**
   - `docker-compose.yml` подключает `env_file: - .env` без зашитых fallback-ключей; `.env` добавлен в `.gitignore`.
   - Для `/app/tdlib-sessions` и `/app/uploads` используются Docker named volumes (`tdlib_sessions`, `uploads_data`), размещённые в Linux ext4-ФС Docker, а не bind-mount на Windows NTFS.
3. **Ленивая фоновая докачка аватарок Telegram с circuit-breaker:**
   - `TelegramMapper.copyCachedAvatar` копирует аватар синхронно только при наличии готового локального файла в кэше TDLib (`isDownloadingCompleted`).
   - `TelegramConnector.syncChats` не делает сетевых вызовов `TdApi.DownloadFile`; некэшированные аватарки передаются в фоновый виртуальный поток `startBackgroundAvatarSync` (пауза 350 мс между запросами, дедупликация активных задач по `accountId` через `avatarSyncInProgress`).
   - `TelegramMapper.downloadAvatar` при `FLOOD_WAIT` **или** `TimeoutException` выбрасывает `IllegalStateException`, по которому фоновый цикл немедленно прерывается.

## Alternatives Considered

### Увеличить таймаут `DownloadFile` в синхронном `syncChats`
- Минусы: при `FLOOD_WAIT_60` HTTP-запрос синхронизации чатов зависал бы на минуты, удерживая пользователя без списка чатов.
- Отклонено в пользу немедленного возврата списка чатов с кэшированными аватарками и фоновой докачкой.

### Использовать bind-mount `./tdlib-sessions:/app/tdlib-sessions` на Windows
- Минусы: прослойка WSL2 9p/NTFS не гарантирует семантику POSIX `rename`/`stat` и блокировок SQLite, что вызывает ошибки `Binlog.cpp` в TDLib.
- Отклонено в пользу named volume `tdlib_sessions` (при необходимости миграции сессий — копирование через `docker cp` с `chown -R appuser:appuser`).

## Consequences
- Весь стек (PostgreSQL, Mattermost, Spring Boot API + React SPA) поднимается одной командой `docker compose up -d --build` при наличии `.env`.
- Синхронизация чатов Telegram не блокируется загрузкой аватарок и не разгоняет `FLOOD_WAIT` серией повторных `DownloadFile`.
- При обновлении `APP_ENCRYPTION_KEY` в `.env` ранее зашифрованные аккаунты (Mattermost/Email) требуют переподключения; при переходе на новый `JWT_SECRET` требуется стандартный Base64 (`>= 32` байт).
