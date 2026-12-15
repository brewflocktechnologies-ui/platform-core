package com.brewflock.platformservice.authorization.internal;

import com.brewflock.platformservice.authorization.AuthorizationService;
import com.brewflock.platformservice.problem.DomainException;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Combines the policies. A tenant role applies everywhere in the tenant; an organization role also in that
 * organization's workspaces; a workspace role only in its workspace.
 */
@Service
class PostgresAuthorizationService implements AuthorizationService {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresAuthorizationService.class);

    private final TenantAuthorizationPolicy tenants;
    private final OrganizationAuthorizationPolicy organizations;
    private final WorkspaceAuthorizationPolicy workspaces;
    private final RolePermissionEvaluator roles;
    private final ResourceOwnershipVerifier resources;
    private final MeterRegistry meters;

    PostgresAuthorizationService(TenantAuthorizationPolicy tenants, OrganizationAuthorizationPolicy organizations,
                                 WorkspaceAuthorizationPolicy workspaces, RolePermissionEvaluator roles,
                                 ResourceOwnershipVerifier resources, MeterRegistry meters) {
        this.tenants = tenants;
        this.organizations = organizations;
        this.workspaces = workspaces;
        this.roles = roles;
        this.resources = resources;
        this.meters = meters;
    }

    @Override
    public TenantGrant requireTenant(UUID userId, UUID tenantId, String permission) {
        var membership = tenants.membership(userId, tenantId).orElseThrow(() -> denied("no_membership"));
        if (!membership.tenantActive()) {
            throw denied("tenant_inactive");
        }
        Set<String> permissions = roles.permissions(membership.roleCode());
        if (!permissions.contains(permission)) {
            throw denied("permission");
        }
        return new TenantGrant(membership.id(), permissions);
    }

    @Override
    public Set<String> onOrganization(UUID userId, UUID tenantId, UUID organizationId) {
        return resources.organization(tenantId, organizationId).map(organization -> {
            Set<String> permissions = fromTenant(userId, tenantId);
            if (organization.active() && !permissions.isEmpty()) {
                organizations.role(userId, tenantId, organizationId)
                        .ifPresent(role -> permissions.addAll(roles.permissions(role)));
            }
            return Set.copyOf(permissions);
        }).orElse(Set.of());
    }

    @Override
    public Set<String> aboveWorkspace(UUID userId, UUID tenantId, UUID workspaceId) {
        return resources.workspace(tenantId, workspaceId)
                .map(workspace -> onOrganization(userId, tenantId, workspace.organizationId()))
                .orElse(Set.of());
    }

    @Override
    public Set<String> onWorkspace(UUID userId, UUID tenantId, UUID workspaceId) {
        var permissions = new HashSet<>(aboveWorkspace(userId, tenantId, workspaceId));
        permissions.addAll(insideWorkspace(userId, tenantId, workspaceId));
        return Set.copyOf(permissions);
    }

    @Override
    public Set<String> insideWorkspace(UUID userId, UUID tenantId, UUID workspaceId) {
        var workspace = resources.workspace(tenantId, workspaceId).orElse(null);
        if (workspace == null || !workspace.active() || fromTenant(userId, tenantId).isEmpty()) {
            return Set.of();
        }
        var organization = resources.organization(tenantId, workspace.organizationId()).orElse(null);
        if (organization == null || !organization.active()
                || organizations.role(userId, tenantId, organization.id()).isEmpty()) {
            return Set.of();
        }
        return workspaces.role(userId, tenantId, workspaceId).map(roles::permissions).orElse(Set.of());
    }

    @Override
    public Set<String> forRemovalInOrganization(UUID userId, UUID tenantId, UUID organizationId) {
        return resources.organization(tenantId, organizationId).map(organization -> {
            Set<String> permissions = fromTenant(userId, tenantId);
            if (!permissions.isEmpty()) {
                organizations.role(userId, tenantId, organizationId)
                        .ifPresent(role -> permissions.addAll(roles.permissions(role)));
            }
            return Set.copyOf(permissions);
        }).orElse(Set.of());
    }

    @Override
    public Set<String> forRemovalInWorkspace(UUID userId, UUID tenantId, UUID workspaceId) {
        return resources.workspace(tenantId, workspaceId).map(workspace -> {
            var permissions = new HashSet<>(forRemovalInOrganization(userId, tenantId, workspace.organizationId()));
            if (organizations.role(userId, tenantId, workspace.organizationId()).isPresent()
                    && !permissions.isEmpty()) {
                workspaces.role(userId, tenantId, workspaceId)
                        .ifPresent(role -> permissions.addAll(roles.permissions(role)));
            }
            return Set.copyOf(permissions);
        }).orElse(Set.of());
    }

    @Override
    public boolean workspaceOpen(UUID tenantId, UUID workspaceId) {
        return resources.workspace(tenantId, workspaceId)
                .filter(workspace -> workspace.active() && resources.organization(tenantId, workspace.organizationId())
                        .filter(ResourceOwnershipVerifier.Organization::active).isPresent())
                .isPresent();
    }

    @Override
    public boolean workspaceExists(UUID tenantId, UUID workspaceId) {
        return resources.workspace(tenantId, workspaceId).isPresent();
    }

    @Override
    public void require(Set<String> permissions, String permission) {
        if (!permissions.contains(permission)) {
            throw denied("resource_permission");
        }
    }

    /** What the tenant role gives, and nothing without an active membership of an active tenant. */
    private Set<String> fromTenant(UUID userId, UUID tenantId) {
        return tenants.membership(userId, tenantId).filter(TenantAuthorizationPolicy.Membership::tenantActive)
                .<Set<String>>map(membership -> new HashSet<>(roles.permissions(membership.roleCode())))
                .orElseGet(HashSet::new);
    }

    // The same answer for every reason: a caller learns nothing about what they are not part of
    private DomainException denied(String reason) {
        meters.counter("tenancy.access.denied", "reason", reason).increment();
        LOG.warn("Access denied: {}", reason);
        return new DomainException(DomainException.Kind.DENIED, "Access denied");
    }
}
