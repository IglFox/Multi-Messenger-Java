# domain/enums

## Overview
Defines core domain enumerations for messenger providers, account connection lifecycle states, chat types, and message directions.

## Interface
- `[AccountStatus.java:AccountStatus]` - Enum (`PENDING`, `WAIT_CODE`, `WAIT_PASSWORD`, `ACTIVE`, `ERROR`, `DISCONNECTED`)
- `[ChatType.java:ChatType]` - Enum (`PRIVATE`, `GROUP`, `EMAIL_THREAD`)
- `[MessageDirection.java:MessageDirection]` - Enum (`INCOMING`, `OUTGOING`)
- `[PresenceMode.java:PresenceMode]` - Enum (`AUTO`, `MANUAL`)
- `[PresenceStatus.java:PresenceStatus]` - Enum (`ONLINE`, `OFFLINE`, `AWAY`, `DND`, `RECENTLY`, `UNKNOWN`)
- `[ProviderType.java:ProviderType]` - Enum (`TELEGRAM`, `MATTERMOST`, `EMAIL`)

## Invariants
- None

## Side Effects
- None

## Verification
- Run: `mvn test`
