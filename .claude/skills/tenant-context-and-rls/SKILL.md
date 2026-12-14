---
name: tenant-context-and-rls
description: Use when adding or changing anything tenant-scoped in platform-core (endpoint, query, table, permission), when a query returns no rows or an insert is refused by row-level security, or before declaring tenancy work done.
---

# Tenant-scoped work

## The only way in

Call `TenantAccess.read` or `change` (module `tenancy`). It verifies the caller's active membership, the tenant's status and the permission, then runs your work in one transaction with `app.tenant_id` set. Use `change` for anything that writes: it locks the tenant row first.

Never take a tenant id from a request and set it yourself: row-level security trusts whatever is set.

## Rules

- Filter by `tenant_id` in the SQL as well; row-level security is the backstop.
- Permissions are data (`platform.role_permission`), decided only in the `authorization` module. Check a permission (`authorization.Permissions`), not a role name.
- A new tenant table: `tenant_id`, forced RLS with `USING` and `WITH CHECK` on `app.tenant_id`, composite foreign keys, grants to `platform_app_rw`, and a two-tenant case in `platform-db/db/tests/rls.sql`. All in `platform-db`.
- A user-scoped policy (`app.user_id`) is `FOR SELECT`, applies only when no tenant is set, and is listed by name in `rls.sql`.
- No tenant or user id in metric tags.

## A query returns nothing

Run outside `TenantAccess`, or in a transaction without the setting. An insert refused with "violates row-level security policy" means the row's `tenant_id` differs from the setting.

## Before done

`mvn clean verify` (`TenancyIT` and `PoolIsolationIT` must run, not skip), `rls.sql`, Bruno folder `Tenancy`.

## Below the tenant: organizations and workspaces

- Every decision is made by `authorization.AuthorizationService`; `organization.internal.Access` looks resources up and asks it. Tenant roles apply everywhere in the tenant, an organization admin's role also in its workspaces.
- Using a workspace is `insideWorkspace`: explicit, active membership of the workspace and its organization. Administration never implies it.
- Revoking a membership revokes those below it in the same transaction. Removing access is allowed whatever the state of the place; granting it is not.
- Look every resource up by tenant and its parent, never by id alone.
