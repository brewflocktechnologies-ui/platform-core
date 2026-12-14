# Phase 4 implementation report (PRODUCTOPS-11), 2026-12-14

| Delivered | Where |
|---|---|
| Tenant registry and lifecycle: create with first owner, look up, rename, suspend, activate | `tenancy`, `/api/v1/tenants` |
| Memberships: add, list, change role, revoke; the last owner stays | `tenancy`, `/api/v1/memberships` |
| Tenant selection and context | `X-Tenant-ID`, `TenantAccess`, transaction-local `app.tenant_id` |
| A user's own tenants | `GET /api/v1/me/tenants` |
| Idempotent provisioning, audit entries, outbox events | same transaction as the change |
| RLS on `tenant`, user-scoped read policies, role scope constraint, `TENANT_MEMBER` | platform-db migrations V21-V24 and dml V8.1 |
| Platform administrator | Keycloak realm role `platform-admin`; `scripts/keycloak-dev-users.sh` for an existing local realm |
| Contract, problem details, metrics | `openapi.yaml`, RFC 9457, `tenancy.*` counters |
| Bruno, skill | `BRUNO/Tenancy`, `.claude/skills/tenant-context-and-rls` |

Decisions: `PHASE4_IMPLEMENTATION_PLAN.md`.

## Limits
- No endpoint adds or replaces an owner from the platform side: if every owner of a tenant is disabled, it needs a database fix.
- Members are added by platform user id and must have signed in once; no invitations.
- Outbox events are written and not published.
- No list of all tenants for administrators; lookup is by id.
- The 401 and 403 bodies of Phase 3 changed to problem details: a client reading `error` must read `detail`.
- Agents: no new agent definitions; one independent reviewer ran as a subagent, and the existing skills were reused.
