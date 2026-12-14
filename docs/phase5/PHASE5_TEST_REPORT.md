# Phase 5 test report, 2026-12-14

| What | Result |
|---|---|
| `mvn clean verify`: unit | 43 passed, 0 skipped |
| Database tests: `IdentityIT` 7, `TenancyIT` 11, `OrganizationIT` 8, `PoolIsolationIT` 1 | 27 passed, 0 skipped; `TenancyIT` rerun after the last contract edit |
| `platform-db/db/tests/rls.sql` on the local database | passed |
| Native image | built; no restarts |
| Bruno `Organization` (the work item's demonstration) | 41/41 requests, 48/48 assertions |
| Bruno `Tenancy`, `Identity`, `Identity blocked` | 25/25, 12/12, 2/2 |
| Log | no tokens; the only errors are failed trace exports, the monitoring stack being off |
| Audit entries for organizations, workspaces and memberships | present |

Covered by integration tests only: revocation racing an add, concurrent adds, wrong-parent ids, admins of a suspended place.

Not tested: load, Stage, response field names and status codes against the contract (request fields, operations and parameters are compared), a fresh migration of the whole set outside Testcontainers.
