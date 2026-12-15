package com.brewflock.platformservice.authorization;

import java.util.Set;
import java.util.UUID;

/**
 * Evaluates permissions from memberships and roles in PostgreSQL. Call it inside the tenant's transaction:
 * it reads under row-level security, so without that setting nothing is found and everything is denied.
 * An unknown resource, another tenant's resource and a missing membership all give no permission.
 *
 * <p>The contract names no store, so an external engine can replace the implementation if ever justified.
 */
public interface AuthorizationService {

    /** A verified active membership of an active tenant. */
    record TenantGrant(UUID membershipId, Set<String> permissions) {
    }

    /** The caller's grant in the tenant, holding {@code permission}; refuses otherwise. */
    TenantGrant requireTenant(UUID userId, UUID tenantId, String permission);

    /** Tenant roles, plus the user's organization role while the organization is active. */
    Set<String> onOrganization(UUID userId, UUID tenantId, UUID organizationId);

    /** What reaches a workspace from above it: what decides its lifecycle. */
    Set<String> aboveWorkspace(UUID userId, UUID tenantId, UUID workspaceId);

    /** From above, plus the user's explicit membership of the workspace. */
    Set<String> onWorkspace(UUID userId, UUID tenantId, UUID workspaceId);

    /**
     * What explicit membership alone gives: empty unless workspace and organization are active and the user
     * belongs to both. No tenant or organization role opens a workspace by itself.
     */
    Set<String> insideWorkspace(UUID userId, UUID tenantId, UUID workspaceId);

    /** For revoking only: the user's roles count whatever the state of the organization. */
    Set<String> forRemovalInOrganization(UUID userId, UUID tenantId, UUID organizationId);

    /** For revoking only: the user's roles count whatever the state of the workspace and organization. */
    Set<String> forRemovalInWorkspace(UUID userId, UUID tenantId, UUID workspaceId);

    /** Whether the workspace and its organization are both active. */
    boolean workspaceOpen(UUID tenantId, UUID workspaceId);

    /** Whether the tenant has such a workspace at all: tells "no such thing" from "not allowed". */
    boolean workspaceExists(UUID tenantId, UUID workspaceId);

    /** Refuses unless the permission is among those given. */
    void require(Set<String> permissions, String permission);
}
