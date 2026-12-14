# Phase 5 baseline (before this work), 2026-12-14

| Item | Found |
|---|---|
| Modules | `config`, `identity`, `tenancy` (`TenantAccess`, `TenantContext`) |
| Tables | `organization`, `organization_membership`, `workspace`, `workspace_membership` exist from PRODUCTOPS-9 with forced RLS, composite tenant keys and role-scope constraints |
| Roles | `ORG_ADMIN`, `WORKSPACE_ADMIN`, `WORKSPACE_MEMBER`; no ordinary organization role |
| Rights | `ORG_ADMIN` has `organization.read`, `organization.manage` only |
| Tests | 62, including tenancy on the real schema; contract in `docs/phase4` |
