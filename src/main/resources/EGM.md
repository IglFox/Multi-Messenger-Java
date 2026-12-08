# resources

## Overview
Spring Boot runtime configuration and database migration resources for the `multi-messenger` application.

## Interface
- `application.yml`: Core Spring Boot configuration:
  - `spring.application.name`: `multi-messenger`
  - `spring.threads.virtual.enabled`: `true`
  - `spring.servlet.multipart`: `max-file-size: 10MB`, `max-request-size: 10MB`
  - `spring.datasource`: `${SPRING_DATASOURCE_URL}`, `${SPRING_DATASOURCE_USERNAME}`, `${SPRING_DATASOURCE_PASSWORD}`
  - `spring.jpa`: `hibernate.ddl-auto: validate`, `show-sql: false`
  - `spring.flyway.enabled`: `true`
  - `server.error.include-message`: `always`
  - `app.jwt`: `secret: ${JWT_SECRET}`, `expiration-ms: 86400000` (24 hours)
  - `app.encryption.key`: `${APP_ENCRYPTION_KEY}` (32-byte / 256-bit Base64 key)
  - `app.telegram`: `api-id: ${TELEGRAM_API_ID:0}`, `api-hash: ${TELEGRAM_API_HASH:}`, `use-test-dc: ${TELEGRAM_USE_TEST_DC:false}`, `sessions-dir: ./tdlib-sessions`
  - `app.security.allow-private-hosts`: `${APP_ALLOW_PRIVATE_HOSTS:false}`
  - `app.storage.uploads-dir`: `./uploads`
  - `logging.level.it.tdlight`: `WARN`
- `application-dev.yml`: Development profile overrides:
  - `spring.datasource`: defaults to `jdbc:postgresql://localhost:5433/messenger` (`messenger`/`messenger`)
  - `spring.jpa`: `show-sql: false`, `properties.hibernate.format_sql: true`
  - `app.security.allow-private-hosts`: `true`
  - `app.jwt.secret` & `app.encryption.key`: fallback dev Base64 keys
- `application-local.yml.example`: Example template for the `local` Spring profile (local datasource, Telegram API credentials, and dev overrides).
- `db`: [./db/EGM.md](./db/EGM.md) - Database schema migration resources.

## Invariants
- `spring.jpa.hibernate.ddl-auto: validate` requires Flyway migrations (`spring.flyway.enabled: true`) to match all JPA entities at startup.
- Production deployments must supply `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `JWT_SECRET` (Base64 >= 32 bytes), and `APP_ENCRYPTION_KEY` (Base64 = 32 bytes) via environment variables; dev profile fallbacks in `application-dev.yml` are for local development only.
- Multipart upload payloads are bounded to `10MB` per file and per request.

## Side Effects
- Reads environment variables (`SPRING_DATASOURCE_*`, `JWT_SECRET`, `APP_ENCRYPTION_KEY`, `APP_ALLOW_PRIVATE_HOSTS`, `TELEGRAM_API_ID`, `TELEGRAM_API_HASH`, `TELEGRAM_USE_TEST_DC`) at startup.
- Configures local filesystem directories `./tdlib-sessions` (TDLib sessions) and `./uploads` (uploaded attachments), plus Flyway SQL execution against the configured PostgreSQL datasource.

## Verification
- Run: `mvn test`
