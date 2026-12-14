package com.brewflock.platformservice.organization.internal;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.IdempotencyKeys;
import com.brewflock.platformservice.tenancy.TenantContext;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.UUID;

/** Organizations and workspaces: create, read, rename, and their lifecycle. */
@Service
class Organizations {

    record Created(Unit unit, boolean created) {
    }

    record WorkspaceContext(UUID workspaceId, UUID organizationId, UUID userId, Set<String> permissions) {
    }

    private final Access access;
    private final OrganizationStore store;
    private final Changes changes;
    private final IdempotencyKeys idempotency;

    Organizations(Access access, OrganizationStore store, Changes changes, IdempotencyKeys idempotency) {
        this.access = access;
        this.store = store;
        this.changes = changes;
        this.idempotency = idempotency;
    }

    // ---- organizations ----

    /** Tenant-wide readers see all of them; everyone else those they belong to. */
    Page<Unit> organizations(Jwt token, UUID tenantId, int page, int size) {
        return access.read(token, tenantId, context -> {
            UUID only = context.may(Permissions.ORGANIZATION_READ) ? null : context.userId();
            return new Page<>(store.organizations(tenantId, only, size, (long) page * size), page, size,
                    store.organizationCount(tenantId, only));
        });
    }

    Unit organization(Jwt token, UUID tenantId, UUID id) {
        return access.read(token, tenantId, context -> {
            Unit organization = access.organization(tenantId, id);
            access.require(access.onOrganization(context, organization), Permissions.ORGANIZATION_READ);
            return organization;
        });
    }

    Created createOrganization(Jwt token, UUID tenantId, String key, String name) {
        return access.change(token, tenantId,
                context -> access.require(context.permissions(), Permissions.ORGANIZATION_MANAGE),
                context -> {
                    UUID id = UUID.randomUUID();
                    var earlier = idempotency.claim(context.userId(), key,
                            "organization\n" + tenantId + '\n' + name, id);
                    if (earlier.isPresent()) {
                        return new Created(access.organization(tenantId, earlier.get()), false);
                    }
                    store.insertOrganization(tenantId, id, name, context.userId());
                    changes.record(context, "organization", "created", id, null);
                    return new Created(access.organization(tenantId, id), true);
                });
    }

    Unit renameOrganization(Jwt token, UUID tenantId, UUID id, String name) {
        return access.change(token, tenantId,
                context -> access.require(access.onOrganization(context, access.organization(tenantId, id)),
                        Permissions.ORGANIZATION_MANAGE),
                context -> {
                    Unit organization = access.organization(tenantId, id);
                    requireActive(organization);
                    store.update("organization", tenantId, id, name, organization.status(), context.userId());
                    changes.record(context, "organization", "updated", id, null);
                    return access.organization(tenantId, id);
                });
    }

    // A level's lifecycle is decided from above it: an organization by the tenant's administrators
    Unit moveOrganization(Jwt token, UUID tenantId, UUID id, Status next) {
        return access.change(token, tenantId,
                context -> access.require(context.permissions(), Permissions.ORGANIZATION_MANAGE),
                context -> move(context, "organization", access.organization(tenantId, id), next));
    }

    // ---- workspaces ----

    Page<Unit> workspaces(Jwt token, UUID tenantId, UUID organizationId, int page, int size) {
        return access.read(token, tenantId, context -> {
            Unit organization = access.organization(tenantId, organizationId);
            var permissions = access.onOrganization(context, organization);
            access.require(permissions, Permissions.ORGANIZATION_READ);
            UUID only = permissions.contains(Permissions.WORKSPACE_READ) ? null : context.userId();
            return new Page<>(store.workspaces(tenantId, organizationId, only, size, (long) page * size), page, size,
                    store.workspaceCount(tenantId, organizationId, only));
        });
    }

    /** The workspaces the caller belongs to in this tenant, whatever else they may administer. */
    Page<Unit> ownWorkspaces(Jwt token, UUID tenantId, int page, int size) {
        return access.read(token, tenantId, context -> new Page<>(
                store.workspaces(tenantId, null, context.userId(), size, (long) page * size), page, size,
                store.workspaceCount(tenantId, null, context.userId())));
    }

    Unit workspace(Jwt token, UUID tenantId, UUID id) {
        return access.read(token, tenantId, context -> {
            Unit workspace = access.workspace(tenantId, id);
            access.require(access.onWorkspace(context, workspace), Permissions.WORKSPACE_READ);
            return workspace;
        });
    }

    /** Entering a workspace: explicit, active membership only. */
    WorkspaceContext enter(Jwt token, UUID tenantId, UUID id) {
        return access.read(token, tenantId, context -> {
            Unit workspace = access.workspace(tenantId, id);
            var permissions = access.insideWorkspace(context, workspace);
            access.require(permissions, Permissions.WORKSPACE_READ);
            return new WorkspaceContext(id, workspace.organizationId(), context.userId(), permissions);
        });
    }

    Created createWorkspace(Jwt token, UUID tenantId, UUID organizationId, String key, String name) {
        return access.change(token, tenantId,
                context -> access.require(
                        access.onOrganization(context, access.organization(tenantId, organizationId)),
                        Permissions.WORKSPACE_MANAGE),
                context -> {
                    UUID id = UUID.randomUUID();
                    var earlier = idempotency.claim(context.userId(), key,
                            "workspace\n" + tenantId + '\n' + organizationId + '\n' + name, id);
                    if (earlier.isPresent()) {
                        return new Created(access.workspace(tenantId, earlier.get()), false);
                    }
                    requireActive(access.organization(tenantId, organizationId));
                    store.insertWorkspace(tenantId, id, organizationId, name, context.userId());
                    changes.record(context, "workspace", "created", id, null);
                    return new Created(access.workspace(tenantId, id), true);
                });
    }

    Unit renameWorkspace(Jwt token, UUID tenantId, UUID id, String name) {
        return access.change(token, tenantId,
                context -> access.require(access.onWorkspace(context, access.workspace(tenantId, id)),
                        Permissions.WORKSPACE_MANAGE),
                context -> {
                    Unit workspace = access.workspace(tenantId, id);
                    requireActive(workspace);
                    requireActive(access.organization(tenantId, workspace.organizationId()));
                    store.update("workspace", tenantId, id, name, workspace.status(), context.userId());
                    changes.record(context, "workspace", "updated", id, null);
                    return access.workspace(tenantId, id);
                });
    }

    Unit moveWorkspace(Jwt token, UUID tenantId, UUID id, Status next) {
        return access.change(token, tenantId,
                context -> access.require(access.aboveWorkspace(context, access.workspace(tenantId, id)),
                        Permissions.WORKSPACE_MANAGE),
                context -> {
                    Unit workspace = access.workspace(tenantId, id);
                    if (next != Status.ARCHIVED
                            && access.organization(tenantId, workspace.organizationId()).status() == Status.ARCHIVED) {
                        throw new DomainException(DomainException.Kind.CONFLICT, "Its organization is archived");
                    }
                    return move(context, "workspace", workspace, next);
                });
    }

    // Asking for the state it already has changes and records nothing
    private Unit move(TenantContext context, String type, Unit unit, Status next) {
        if (unit.status() == next) {
            return unit;
        }
        if (!unit.status().canBecome(next)) {
            throw new DomainException(DomainException.Kind.CONFLICT, "An " + unit.status() + " " + type
                    + " cannot become " + next);
        }
        store.update(type, context.tenantId(), unit.id(), unit.name(), next, context.userId());
        changes.record(context, type, switch (next) {
            case ACTIVE -> "activated";
            case SUSPENDED -> "suspended";
            case ARCHIVED -> "archived";
        }, unit.id(), null);
        return new Unit(unit.id(), unit.organizationId(), unit.name(), next, unit.createdAt());
    }

    static void requireActive(Unit unit) {
        if (!unit.active()) {
            throw new DomainException(DomainException.Kind.CONFLICT, "It is not active");
        }
    }
}
