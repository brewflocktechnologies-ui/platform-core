# Phase 6A test report, 2026-12-15

| What | Result |
|---|---|
| `mvn clean verify`: unit | 43 passed, 0 skipped |
| integration, on PostgreSQL 18 and a real Unleash 8.4.0 | 41 passed, 0 skipped |
| of which `FeatureIT` and `FlagsUnavailableIT` | rollout against entitlement, tenant targeting, outage and recovery, cold start without the server, every plan and subscription state, overrides, access rules, support modes, concurrent plan changes, failed lookup |
| `platform-db/db/tests/rls.sql` on the local database | passed |
| Compose validation, local and stage | 8/8 |
| Start and persistence (`verify-local.sh --persistence`) with Unleash | 43/43 |
| Native image | builds and runs with the Unleash engine |
| Bruno on the native image | Features 25/25, Identity 12/12, Tenancy 25/25, Organization 41/41, Health 5/5, blocked user 2/2 |
| Outage with the native image | AI chat stays allowed while Unleash is stopped and after the application restarts; a change after recovery arrives |
| Flag propagation | within 10 s, also after a start while Unleash was down |
| Logs | no token or secret; no errors besides trace export (monitoring off) |

An earlier outage demonstration was discarded: the script's pause returned at once, so it measured nothing.

Not tested: load, Stage, many tenants evaluating at once, response status codes against the contract, container image vulnerabilities.
