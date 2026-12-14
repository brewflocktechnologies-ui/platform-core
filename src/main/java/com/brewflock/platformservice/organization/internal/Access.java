package com.brewflock.platformservice.organization.internal;

import com.brewflock.platformservice.authorization.AuthorizationService;
import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.TenantAccess;
import com.brewflock.platformservice.tenancy.TenantContext;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Looks resources of the tenant up, asks the authorization service, and takes the lock for changes. */
@Component
class Access {

    // Any active member of the tenant passes this; the resource's own permission is checked next
    private static final String MEMBER = Permissions.TENANT_READ;

    private final TenantAccess tenants;
    private final OrganizationStore store;
    private final AuthorizationService authorization;

    Access(TenantAccess tenants, OrganizationStore store, AuthorizationService authorization) {
        this.tenants = tenants;
        this.store = store;
        this.authorization = authorization;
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

    Set<String> onOrganization(TenantContext context, Unit organization) {
        return authorization.onOrganization(context.userId(), context.tenantId(), organization.id());
    }

    Set<String> aboveWorkspace(TenantContext context, Unit workspace) {
        return authorization.aboveWorkspace(context.userId(), context.tenantId(), workspace.id());
    }

    Set<String> onWorkspace(TenantContext context, Unit workspace) {
        return authorization.onWorkspace(context.userId(), context.tenantId(), workspace.id());
    }

    Set<String> insideWorkspace(TenantContext context, Unit workspace) {
        return authorization.insideWorkspace(context.userId(), context.tenantId(), workspace.id());
    }

    /** For revoking only; looks the place up first, so that an unknown one is 404. */
    Set<String> forRemoval(Level level, TenantContext context, UUID parentId) {
        return level == Level.ORGANIZATION
                ? authorization.forRemovalInOrganization(context.userId(), context.tenantId(),
                organization(context.tenantId(), parentId).id())
                : authorization.forRemovalInWorkspace(context.userId(), context.tenantId(),
                workspace(context.tenantId(), parentId).id());
    }

    void require(Set<String> permissions, String permission) {
        authorization.require(permissions, permission);
    }
}
