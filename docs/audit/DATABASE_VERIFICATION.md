# Database verification (Phase 2)

On a throwaway PostgreSQL 18.7 with the migrator image, then the local database.

| Check | Result |
|---|---|
| Fresh install: 57 DDL, 7 DML; verify | PASS |
| Second run applies nothing; seed scripts repeatable | PASS |
| `roles.sql` twice | PASS |
| Existing local history (57 applied, 0 failed) with Flyway 13 | PASS |
| 20 tables, primary keys, 10 `tenant_id` tables with forced RLS, `USING` and `WITH CHECK` | PASS |
| Duplicate tenant key, duplicate identity, invalid and cross-tenant references, duplicate membership | PASS, rejected |
| A workspace role given as a tenant role | **FAIL**, accepted (M5) |
| RLS-001 to RLS-006 as `platform_app` with its own password, including reuse of one session for two tenants | PASS |
| RLS-007, RLS-008: DDL and disabling RLS | PASS, refused |
| No superuser or BYPASSRLS, owns no table, no DELETE, cannot read Flyway history or become the migrator | PASS |
| `tenant` rows visible without a tenant context | visible (M4) |
| SECURITY DEFINER functions | none |
| Foreign keys without a leading index | 12 (L10) |
| `db/tests/rls.sql` passes, and fails when FORCE is removed | PASS |
| Stage environment accepted; wrong working directory refused | PASS |

Reference rows: 1 product, 3 plans, 5 capabilities, 5 roles, 8 permissions, 21 role permissions, 3 plan capabilities.
