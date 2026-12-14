# Bruno regression results, 2026-12-14

`@usebruno/cli` 4.4.0 against the application on the JVM with local Keycloak and PostgreSQL. No mocks. Secrets passed as process environment variables; no token is stored in the collection.

| Run | Environment | Requests | Tests | Assertions | Duration |
|---|---|---|---|---|---|
| `Identity` | Local Gateway | 12/12 | 5/5 | 22/22 | 2.7 s |
| `Identity` | Local Direct | 12/12 | 5/5 | 22/22 | 2.0 s |
| `Identity blocked`, user SUSPENDED | Local Gateway | 2/2 | - | 3/3 | - |
| `Identity blocked`, user DELETED | Local Gateway | 2/2 | - | 3/3 | - |

Skipped: none. The user was set back to ACTIVE afterwards.

Covered: valid, missing, tampered, ID, expired (a real token after its lifetime), wrong realm, wrong audience and malformed tokens; first and repeated sign-in; response fields and content type. `Identity persistence` across an application restart was checked by script (see `AUTHENTICATION_VERIFICATION.md`). The `Health and docs` folder was not part of this run.
