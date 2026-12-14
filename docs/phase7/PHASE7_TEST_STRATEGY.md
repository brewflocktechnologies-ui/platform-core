# Phase 7 test strategy

| Layer | Tool | Runs against |
|---|---|---|
| Domain, security rules, module boundaries | `mvn verify` | Testcontainers: real schema, real Unleash |
| Schema, grants, row-level security | platform-db `db/tests/rls.sql`, disposable migration audit | disposable and local databases |
| API behaviour, positive and negative | Bruno | the native image through the gateway |
| Contract | `probe.mjs`, `contract-check.mjs` | the same |
| Recovery and concurrency | `reliability.mjs` | the same; containers stopped, never removed |
| Infrastructure | `compose-config.sh`, `verify-local.sh --persistence` | local; stage configuration only |

Ownership: platform-db owns schema tests, platform-infra stack tests, platform-core everything else.
