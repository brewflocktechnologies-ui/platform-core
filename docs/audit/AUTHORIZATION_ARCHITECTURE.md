# Authorization architecture

Keycloak authenticates; `platform-core` authorizes from PostgreSQL; row-level security isolates tenants.

```
controller -> tenancy.TenantAccess (transaction + app.tenant_id) -> organization.Access
                          \                                             |
                           -> authorization.AuthorizationService <------+
                               tenant / organization / workspace policies,
                               RolePermissionEvaluator, ResourceOwnershipVerifier
```

- The service only reads, inside the caller's tenant transaction. Without the setting it finds nothing and denies.
- A resource counts only when found under the tenant. Unknown resources give no permission (the API answers 404 before asking).
- A tenant role applies everywhere in the tenant; an organization admin's also in its workspaces; entering a workspace needs explicit membership.
- Revoking uses roles regardless of the place's status; granting does not.
- Platform administration is the Keycloak realm role `platform-admin`, checked once in `SecurityConfig`.
- Every refusal is the same `403`, counted in `tenancy.access.denied` by reason.
- Permission codes: `authorization.Permissions`. Which role has which: `platform.role_permission`.

An external engine would replace `PostgresAuthorizationService` behind the same interface.

`AuthorizationIT` checks what each of the nine kinds of user holds at each level.
