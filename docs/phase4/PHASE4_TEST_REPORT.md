# Phase 4 test report, 2026-12-14

| What | Result |
|---|---|
| `mvn clean verify`: unit | 43 passed, 0 skipped |
| `IdentityIT` 7, `TenancyIT` 11, `PoolIsolationIT` 1 (PostgreSQL 18, ddl and dml, as `platform_app`) | 19 passed, 0 skipped |
| `platform-db/db/tests/rls.sql` on the local database | passed |
| Migrations on an empty database (67 DDL, 8 DML), second run applies nothing | passed (before the review fixes, which changed no migration) |
| Native image build and start | passed, no restarts, no error or token lines in the log |
| Bruno `Tenancy` against the native container | 25/25 requests, 38/38 assertions |
| Bruno `Identity` | 12/12 requests, 22/22 assertions |
| Bruno `Identity blocked` | 2/2 |
| Metrics on the native container | `tenancy_access_denied`, `tenancy_membership_changes`, `tenancy_tenant_lifecycle` present |
| Compose validation | 8/8 |

The end-to-end demonstration of the work item is the Bruno `Tenancy` folder: two tenants and a third, the same user in two, access to the third refused, revocation and suspension refused at once. Audit entries were checked in the database.

Covered by integration tests only: concurrency (one key, two owners removing each other), pooled connections, cross-tenant membership ids.

Not tested: load, Stage, the contract's status codes and bodies (only paths, methods and parameter names are compared), upgrading a database that already holds memberships.
