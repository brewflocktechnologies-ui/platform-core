# Authorization before this change

| Decision | Where it was made |
|---|---|
| Active member of an active tenant with a permission | `tenancy.internal.TenantAccessService.authorize` |
| Organization and workspace permissions, explicit entry, revocation | `organization.internal.Access` |
| Platform administrator | `SecurityConfig` (realm role `platform-admin`) |
| Owners are managed only with `tenant.manage` | `tenancy.internal.TenantMembers` |
| Data isolation | PostgreSQL row-level security |

Two modules each evaluated memberships and `role_permission` with their own SQL. The rules to preserve are proved by `TenancyIT`, `OrganizationIT` and the Bruno folders, which passed before the change.
