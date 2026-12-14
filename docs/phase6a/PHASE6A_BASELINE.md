# Phase 6A baseline (before this work), 2026-12-15

| Item | Found |
|---|---|
| Stack | Java 25, Spring Boot 4.1.2, Modulith 2.1.1; modules `identity`, `tenancy`, `organization`, `authorization`, `problem`, `config` |
| Tables | `product`, `plan`, `capability`, `plan_capability`, `subscription`, `tenant_capability_override`, `tenant_settings` exist with grants and RLS |
| Reference data | three plans, five capabilities; every plan had only `HUMAN_CHAT` |
| Use of those tables | none, except `tenant_settings` (an empty row per tenant) |
| Feature flags | none |
| Compose | profiles `cache`, `identity`, `storage`, monitoring and tools |
| Tests | 74; contract in `docs/openapi.yaml` |

Compatibility checked: `dev.openfeature:sdk` 1.23.0 and `io.getunleash:unleash-client-java` 12.3.3 (ships native-image configuration and its engine as a native library); the community OpenFeature provider for Unleash is 0.1.3-alpha, so it is not used; `unleashorg/unleash-server` 8.4.0.
