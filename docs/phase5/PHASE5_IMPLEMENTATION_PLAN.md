# Phase 5 plan and decisions

## Decided by the owner
| Question | Decision |
|---|---|
| Ordinary organization members | New role `ORG_MEMBER` (`organization.read`) |
| Administration | Flows down: tenant owners and admins manage everything; an organization admin manages its workspaces. Entering a workspace needs explicit membership |
| Losing a parent membership | Memberships below are revoked in the same transaction; re-adding restores nothing |

## Decided during design
| Decision | Why |
|---|---|
| One module `organization` for organizations and workspaces | One hierarchy and one set of rules; two modules would need events between them |
| `GET /api/v1/workspaces/{id}/context` is what "access" means | The only thing a workspace has yet; later features enter the same way |
| A level's lifecycle is changed from above it | An admin cannot suspend or revive the place they administer |
| Status `ACTIVE`, `SUSPENDED`, `ARCHIVED`; archive instead of delete | Matches the schema; nothing is destroyed |
| Changes are refused in a place that is not active; revocation never is | Removing access must always work |
| Writes use the tenant lock from Phase 4, after an unlocked permission check | Parent checks and cascades cannot interleave |
| `tenancy` publishes `TenantMembershipRevoked`, handled in the same transaction | `tenancy` does not depend on `organization` |
| A role change does not cascade | It removes no membership; permissions are read on each request |
| No last-admin rule below the tenant | Tenant administrators can always manage |
