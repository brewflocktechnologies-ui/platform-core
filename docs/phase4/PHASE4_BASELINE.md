# Phase 4 baseline (before tenancy work), 2026-12-14

| Item | Found |
|---|---|
| Modules | `config`, `identity` (API: `IdentityFacade`, `IdentityPrincipal`) |
| Database | 20 tables; 10 tenant tables with forced RLS on `app.tenant_id`; `tenant` without RLS; role `platform_app` via `platform_app_rw`, read-only on `tenant` |
| Tenant roles | `TENANT_OWNER`, `TENANT_ADMIN`; no role for an ordinary member |
| Security | Keycloak access tokens on `/api/**`; no platform administrator role |
| Tests | Testcontainers helper applying platform-db's `ddl`; test signing key |
| Bruno | `Identity`, `Identity blocked`, health |
