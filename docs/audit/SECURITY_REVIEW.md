# Security review

Independent static review of the refactor, the removal and a pass over Phases 1-5 by an agent that wrote none of it: **no Critical or High finding; no permission granted or denied differently.** Its four findings (one Medium, three Low: stale commands and docs) are fixed. It could not run `git diff`; the unchanged tests cover equivalence.

## Open (owner: platform owner)

| Severity | Finding | When |
|---|---|---|
| Medium | Migrations run as the `postgres` superuser | before Stage |
| Medium | NATS has no authentication | before the first publisher |
| Medium | No CI for platform-core and platform-infra | early in Phase 6 |
| Medium | Host log file repeated in Loki on Windows, which fills the local volume | before relying on local log counts |
| Low | Local Prometheus does not scrape the platform-core container | with the CI work |
| Low | App role may update `external_identity` and create temporary tables | next database change |
| Low | Local Traefik socket and open dashboard; `API_HOST` default; no database connection limits; API docs public by default; inactive migrate workflow uploads a dump; 14 unindexed foreign keys | before Stage |

Closed since the Phase 1-3 audit: tenant registry without RLS, unenforced role scope. Not tested: image vulnerabilities, dependency rescan (no runtime dependency added since it), Stage.
