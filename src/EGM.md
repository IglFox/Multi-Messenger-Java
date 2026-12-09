# src

## Overview
Backend source root containing `main` application code (isolated `connector/` with `connector/model`, `connector/event`, `connector/capability`, `IngestionService`, `HistorySyncService`, Flyway `V1`–`V8`) and `test` (`ArchitectureRulesTest` ArchUnit suite and unit/integration tests).

## Subdirectories & Boundaries
- `main`: [main/EGM.md](./main/EGM.md) - Main Java 21 backend source code and Spring Boot / Flyway resources.
- `test`: [test/EGM.md](./test/EGM.md) - ArchUnit architectural boundary tests and JUnit 5/Mockito service & connector tests.
