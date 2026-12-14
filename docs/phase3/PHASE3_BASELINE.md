# Phase 3 baseline (before identity work)

Work item PRODUCTOPS-7. Recorded from the repositories, 2026-12-14.

| Item | Found |
|---|---|
| Java / Spring Boot / Modulith | 25 / 4.1.2 / 2.1.1 |
| Build | Maven, system `mvn`; GraalVM native image in `Dockerfile` |
| Code | `config` only, after the PRODUCTOPS-7 clean-up (security, OpenAPI, telemetry) |
| Security | HTTP Basic for actuator; everything else denied; no token validation |
| Schema | platform-db: `platform.platform_user`, `platform.external_identity` (unique `(issuer, subject)` and `(user_id, issuer)`) |
| Rights | `platform_app` through `platform_app_rw`: SELECT, INSERT, UPDATE on both tables; no DELETE |
| Keycloak | platform-infra `identity` profile; realm `platform-dev`; issuer `http://auth.platform.localhost/realms/platform-dev`; client `platform-core` with audience mapper; no published port |
| Tests | JUnit 5, Testcontainers PostgreSQL 18 helper, MockMvc |
| Bruno | health requests only |
