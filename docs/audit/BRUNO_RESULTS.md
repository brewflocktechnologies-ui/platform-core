# Bruno results, 2026-12-15

`@usebruno/cli` 4.4.0, environment `Local Gateway`, native container, local Keycloak and PostgreSQL. No mocks.

| Run | Requests | Assertions | Duration |
|---|---|---|---|
| Health and docs | 5/5 | 9/9 | 0.5 s |
| Identity | 12/12 | 22/22 | 1.6 s |
| Tenancy | 25/25 | 38/38 | 2.7 s |
| Organization | 41/41 | 48/48 | 4.3 s |
| Identity blocked | 2/2 | 3/3 | 0.3 s |
| After restart: Identity, Organization | 53/53 | 70/70 | 6.1 s |

138 requests, 0 failed, 0 skipped.
