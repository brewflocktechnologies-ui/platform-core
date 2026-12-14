# Phase 7 security report

Independent static review by an agent that did not write the code: **no Critical finding**, and none in
authentication, object or function authorization, tenant isolation, row-level security or grants.

| # | Severity | Finding | State |
|---|---|---|---|
| 1 | High | The API could not be deployed on stage from what was committed, and the realm was undefined | fixed; reviewed again |
| 2 | Medium | No rate or body-size limits; one tenant's writes could exhaust the connection pool (inferred) | open |
| 3 | Medium | Swagger and the contract are public in any image | open; stage routes `/api/` only |
| 4 | Medium | platform-core has no CI; database tests skip silently without platform-db | open |
| 5 | Medium | No backup or restore for stage | open |
| 6 | Low | Migrations run as superuser | open; fix before stage holds data |
| 7 | Low | Traefik's Docker proxy can read container environments on stage | open |
| 8 | Low | No API to suspend a user or replace a lost sole owner | open |
| 9 | Low | A support mode reads usable while its rollout flag is off | open; matters for chat |
| 10 | Low | Plan `limit_value` is never read | open |
| 11 | Low | The `401` header advertises `/.well-known/oauth-protected-resource`, which answers `401` | open |
| 12 | Low | The local database superuser password is a default word | open; local, loopback only |

Also checked on the running platform: protected actuator endpoints answer 401, BootUI 404, no CORS grant to a
foreign origin, security headers present, no token or generated secret in tracked files or container logs,
264 hostile requests with no server error.
