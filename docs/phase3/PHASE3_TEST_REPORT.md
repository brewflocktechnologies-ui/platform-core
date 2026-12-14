# Phase 3 test report, 2026-12-14

## `mvn clean verify`: passed, 37 tests, 0 skipped

31 unit tests (filter chains, token type, modularity, wiring) and 6 in `IdentityIT` on PostgreSQL 18 with platform-db's migrations, as `platform_app`, with a test signing key: first and repeated sign-in, 12 concurrent first calls (one user, no orphan), unverified e-mail, suspended user (403), no/garbled/expired/wrong-issuer/wrong-audience/ID/forged token (401), no DELETE right.

## End to end with local Keycloak, by script

| Check | JVM | Native container |
|---|---|---|
| First `/api/v1/me` | 200 | 200 |
| Repeat returns the same user | yes | yes |
| No token, tampered signature, ID token, refresh token | 401 | 401 |
| Rows after repeats and an application restart | 1 user, 1 identity | - |

Not run: the Bruno collection itself; expired, wrong-issuer, wrong-audience and suspended cases against real Keycloak (covered by `IdentityIT`); load testing.
