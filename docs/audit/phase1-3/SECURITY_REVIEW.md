# Security review

Static review by an agent that wrote none of the code, plus the live tests. **No authentication bypass, cross-tenant exposure or RLS bypass found.**

## Open findings (owner: platform owner)

| # | Severity | Finding | Plan |
|---|---|---|---|
| M3 | Medium | Migrations run as the `postgres` superuser; `platform_migrator` is unused, and the documented non-local path would fail on ownership | Before Stage: run roles first, migrate as `platform_migrator` |
| M4 | Medium | `platform.tenant` has no RLS; the app role reads every tenant row. No endpoint reads it yet | Decide in Phase 4 how a tenant is found before the context is set, then add the policy |
| M5 | Medium | Memberships accept a role of the wrong scope | New migration in Phase 4, before any membership is written |
| M6 | Medium | NATS has no authentication, also on stage; nothing uses it yet | Before the first publisher |
| M7 | Medium | No CI for platform-core or platform-infra; identity tests skip without a platform-db checkout | Add CI workflows |
| L1 | Low | The app role may update `external_identity` | New migration revoking UPDATE |
| L2 | Low | The app role may create temporary tables | Grant CONNECT only |
| L4 | Low | Local Traefik mounts the Docker socket and its dashboard has no login (machine-local) | Reuse the stage socket proxy |
| L5 | Low | `API_HOST` defaults to the local name on stage | Require it in the stage overlay |
| L6 | Low | No database connection limits; Keycloak could use them all | Size the Keycloak pool |
| L7 | Low | API docs are public by default | Off outside local |
| L8 | Low | The inactive migrate workflow uploads a database dump as a CI artifact | Change before enabling |
| L10 | Low | 12 foreign keys without an index | With the Phase 4 migrations |

## Residual risks
Container images are not scanned. Nothing was run against a Stage server. This is readiness for development on a local machine, not a production certification.
