# ADR-001: Выбор стека backend и БД (Java 21 + Spring Boot + PostgreSQL + Flyway)

## Status
Accepted

## Date
2026-12-04

## Context
Курсовой проект «Мультимессенджер-агрегатор» требует серверную часть на Java, не менее 5 таблиц в БД, понимание работы фреймворка и ORM поверх Java Core ([курсовая.PDF](../assets/курсовая.PDF)). Первоначальный прототип использовал Java 26, голый JDBC (`DatabaseHelper`) и MySQL.

## Decision
Использовать **Java 21 LTS**, **Spring Boot 3.4.3**, **Spring Data JPA (Hibernate)**, **PostgreSQL 16** (в Docker Compose) и **Flyway** (`ddl-auto: validate`).

## Alternatives Considered

### Чистый JDBC без Spring (Javalin / HttpServer)
- Плюсы: полный контроль над Java Core без прокси и магии.
- Минусы: большой объём шаблонного кода для REST, валидации, транзакций, WebSocket и Security.
- Отклонено: Spring Boot ускоряет разработку при сохранении прозрачности (Virtual Threads, JDBC/HikariCP под капотом).

### Java 26 + Spring Boot 4 / MySQL 8
- Плюсы: более новая версия языка; MySQL уже был указан в старом `pom.xml`.
- Минусы: Java 26 — не LTS, возможны конфликты байткода с `tdlight-java` и Hibernate; PostgreSQL лучше подходит для сквозного поиска по сообщениям и строгих ограничений схемы.
- Отклонено: Java 21 LTS + PostgreSQL 16 надёжнее и проще разворачиваются через `docker-compose.yml`.

## Consequences
- Включены Virtual Threads (`spring.threads.virtual.enabled=true`) для эффективного сетевого I/O коннекторов.
- Схема БД версионируется миграциями (`V1__init.sql`..`V5__avatars_and_presence.sql`), а не автогенерацией Hibernate.
- Нативные библиотеки `tdlight-natives` в `pom.xml` изначально фиксировались под `windows_amd64`, а позже были параметризованы через `${tdlight.classifier}` (см. [ADR-011](./ADR-011-docker-single-origin-and-lazy-telegram-avatars.md)).
- На защите необходимо объяснять работу IoC/Reflection, CGLIB-прокси (`@Transactional`), `JOIN FETCH` и пула HikariCP.
