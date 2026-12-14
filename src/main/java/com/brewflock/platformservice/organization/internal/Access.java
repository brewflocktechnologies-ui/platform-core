package com.brewflock.platformservice.organization.internal;

import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.TenantAccess;
import com.brewflock.platformservice.tenancy.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Who may do what below the tenant. A tenant role applies everywhere in the tenant; an organization
 * administrator's role also applies in its workspaces; a workspace role only in that workspace.
 */
@Component
class Access {

    static final String ORGANIZATION_READ = "organization.read";
    static final String ORGANIZATION_MANAGE = "organization.manage";
    static final String WORKSPACE_READ = "workspace.read";
    static final String WORKSPACE_MANAGE = "workspace.manage";
    static final String WORKSPACE_MEMBERS = "workspace.member.manage";
    // Any active member of the tenant passes this; the resource's own permission is checked next
    private static final String MEMBER = "tenant.read";

    private final TenantAccess tenants;
    private final OrganizationStore store;
    private final MeterRegistry meters;

    Access(TenantAccess tenants, OrganizationStore store, MeterRegistry meters) {
        this.tenants = tenants;
        this.store = store;
        this.meters = meters;
    }

    <T> T read(Jwt token, UUID tenantId, Function<TenantContext, T> work) {
        return tenants.read(token, tenantId, MEMBER, work);
    }

    /**
     * Changes run one at a time per tenant. {@code check} runs first without the lock, so that only an
     * authorised caller can take it, and again once it is held.
     */
    <T> T change(Jwt token, UUID tenantId, java.util.function.Consumer<TenantContext> check,
                 Function<TenantContext, T> work) {
        tenants.read(token, tenantId, MEMBER, context -> {
            check.accept(context);
            return Boolean.TRUE;
        });
        return tenants.change(token, tenantId, MEMBER, context -> {
            check.accept(context);
            return work.apply(context);
        });
    }

    Unit organization(UUID tenantId, UUID id) {
        return store.organization(tenantId, id).orElseThrow(() -> unknown("No such organization"));
    }

    Unit workspace(UUID tenantId, UUID id) {
        return store.workspace(tenantId, id).orElseThrow(() -> unknown("No such workspace"));
    }

    private static DomainException unknown(String message) {
        return new DomainException(DomainException.Kind.NOT_FOUND, message);
    }

    /** What the caller holds on an organization. Its own role counts only while it is active. */
    Set<String> onOrganization(TenantContext context, Unit organization) {
        var permissions = new HashSet<>(context.permissions());
        if (organization.active()) {
            store.memberOf(Level.ORGANIZATION, context.tenantId(), organization.id(), context.userId())
                    .filter(Member::active)
                    .ifPresent(m -> permissions.addAll(store.permissions(Level.ORGANIZATION, m.role())));
        }
        return permissions;
    }

    /** What the caller holds on a workspace from above it: what decides its lifecycle. */
    Set<String> aboveWorkspace(TenantContext context, Unit workspace) {
        return onOrganization(context, organization(context.tenantId(), workspace.organizationId()));
    }

    Set<String> onWorkspace(TenantContext context, Unit workspace) {
        var permissions = new HashSet<>(aboveWorkspace(context, workspace));
        permissions.addAll(insideWorkspace(context, workspace));
        return permissions;
    }

    /**
     * What explicit membership gives: empty unless the workspace and its organization are active and the
     * caller belongs to both. No tenant or organization role opens a workspace by itself.
     */
    Set<String> insideWorkspace(TenantContext context, Unit workspace) {
        Unit organization = organization(context.tenantId(), workspace.organizationId());
        boolean inOrganization = store.memberOf(Level.ORGANIZATION, context.tenantId(), organization.id(),
                context.userId()).filter(Member::active).isPresent();
        if (!workspace.active() || !organization.active() || !inOrganization) {
            return Set.of();
        }
        return store.memberOf(Level.WORKSPACE, context.tenantId(), workspace.id(), context.userId())
                .filter(Member::active)
                .map(m -> store.permissions(Level.WORKSPACE, m.role()))
                .orElse(Set.of());
    }

    /**
     * For revoking only: the caller's roles count whatever the state of the place, because taking access
     * away must not depend on it. They must still hold the memberships themselves.
     */
    Set<String> forRemoval(Level level, TenantContext context, UUID parentId) {
        var permissions = new HashSet<>(context.permissions());
        Unit workspace = level == Level.WORKSPACE ? workspace(context.tenantId(), parentId) : null;
        UUID organizationId = workspace == null ? organization(context.tenantId(), parentId).id()
                : workspace.organizationId();
        var inOrganization = store.memberOf(Level.ORGANIZATION, context.tenantId(), organizationId, context.userId())
                .filter(Member::active);
        inOrganization.ifPresent(m -> permissions.addAll(store.permissions(Level.ORGANIZATION, m.role())));
        if (workspace != null && inOrganization.isPresent()) {
            store.memberOf(Level.WORKSPACE, context.tenantId(), workspace.id(), context.userId())
                    .filter(Member::active)
                    .ifPresent(m -> permissions.addAll(store.permissions(Level.WORKSPACE, m.role())));
        }
        return permissions;
    }

    void require(Set<String> permissions, String permission) {
        if (!permissions.contains(permission)) {
            meters.counter("tenancy.access.denied", "reason", "resource_permission").increment();
            throw new DomainException(DomainException.Kind.DENIED, "Access denied");
        }
    }
}
