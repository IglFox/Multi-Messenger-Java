# Документация проекта «Мультимессенджер-агрегатор»

Папка `docs/` содержит материалы для проектирования, разработки и оформления пояснительной записки по ГОСТ согласно [курсовая.PDF](../курсовая.PDF).

## Содержание

1. [architecture.md](./architecture.md) — архитектура системы, выбор стека и работа Spring/ORM поверх Java Core (для защиты).
2. [database.md](./database.md) — описание 6 таблиц БД, связей, ограничений целостности и миграций Flyway.
3. [use-cases.md](./use-cases.md) — бизнес-сущности, роли и 12 автоматизированных бизнес-процессов (`UC-1`…`UC-12`).

## Архитектурные решения (ADR)

- [ADR-001](./decisions/ADR-001-backend-spring-postgresql.md) — Java 21 + Spring Boot + PostgreSQL 16 + Flyway.
- [ADR-002](./decisions/ADR-002-messenger-integrations.md) — выбор каналов: Telegram (TDLib) + Mattermost + Email.
- [ADR-003](./decisions/ADR-003-auth-and-realtime.md) — Stateless JWT, `JwtAuthFilter` без двойной регистрации, STOMP и React.

## Диаграммы (запланировано / в работе)

- `use-case.puml` — актуальная Use Case диаграмма (Telegram + Mattermost + Email, заменить устаревший [uml_diagram.png](../uml_diagram.png) с Discord).
- `er.puml` — актуальная ER-диаграмма на 6 таблиц (расширить [ви.png](../ви.png) таблицей `attachments` и полями внешних ID).
- `bpmn/` — схемы бизнес-процессов в нотации **BPMN 2.0** (для отчёта).
