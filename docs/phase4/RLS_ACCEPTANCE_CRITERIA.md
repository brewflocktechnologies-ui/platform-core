# Phase 4: row-level security acceptance criteria

Phase 4 (tenancy) is accepted only when every criterion has a test that ran, or a recorded owner decision. Builds on [PHASE4_READINESS](../audit/phase1-3/PHASE4_READINESS.md). Schema changes are new migrations in `platform-db`.

## Decisions

D-A: a user-scoped read policy on `app.user_id`. D-B: RLS on `tenant` by its own id. D-C: deferred until there is a publisher.

The questions, as they stood:

| # | Decision | Why |
|---|---|---|
| D-A | How a tenant is chosen at sign-in, and how a user's own tenants are listed | `tenant_membership` shows nothing until a tenant is set. Needs a second, narrow read policy, for example on a transaction-local `app.user_id` |
| D-B | How `platform.tenant` is protected (audit M4) | It has no RLS, so the application role reads every tenant |
| D-C | How the outbox publisher reads across tenants | Under the current policy it sees nothing. Either tenant by tenant, or a separate narrowly granted role; never `BYPASSRLS` for the application role |

## Application (`platform-core`)

| ID | Criterion | Proof | Today |
|---|---|---|---|
| RLS-A1 | One shared mechanism sets the tenant context inside every tenant-scoped transaction | integration test; a call without context returns no rows | met: `TenancyIT` |
| RLS-A2 | Context is transaction-local: `set_config('app.tenant_id', ?, true)`, with the value bound as a parameter. No session-wide `SET` | review; test that the value is gone after commit and after rollback | met: `PoolIsolationIT` |
| RLS-A3 | A pooled connection carries no context to its next user | test through the real pool with size 1: tenant A, then no tenant, then tenant B | met: `PoolIsolationIT` |
| RLS-A4 | The tenant id is set only after the user's active membership is verified; a header, path or body value alone is never trusted | negative test: a signed-in user asks for another tenant and gets 403 | met: `TenancyIT` |
| RLS-A5 | Revoked membership and suspended tenant are refused on the next request | integration tests | met: `TenancyIT` |

RLS trusts whatever id is set. It does not protect against SQL injection, which can set any tenant: queries stay parameterized.

## Database (`platform-db`)

| ID | Criterion | Proof | Today |
|---|---|---|---|
| RLS-D1 | The application role has no superuser, `BYPASSRLS` or table ownership | `db/tests/rls.sql` | met |
| RLS-D2 | Every table with `tenant_id`, including outbox, audit, assignment history and other operational tables, has `ENABLE` and `FORCE`, with `USING` and `WITH CHECK` | `db/tests/rls.sql` | met for the current 10 |
| RLS-D3 | Policies keep the `NULLIF(current_setting(..., true), '')` form: a finished transaction-local setting can read as `''` | review | met |
| RLS-D4 | References between tenant tables include `tenant_id` in the key; foreign-key checks ignore RLS | two-tenant negative test per new reference | met for current tables |
| RLS-D5 | No `SECURITY DEFINER` function without review; views use `security_invoker` | `rls.sql` or review | none exist |
| RLS-D6 | Every new table is tested as `platform_app`, not only as the owner: read, write and reference across two tenants | extend `db/tests/rls.sql` | pattern in place |
| RLS-D7 | A new policy added for D-A or D-C is allowed by name in `rls.sql`, which today requires `app.tenant_id` in every policy | the script passes | - |
| RLS-D8 | Migrations do not run as the superuser (audit M3) before any Stage deployment | stage run | open |
