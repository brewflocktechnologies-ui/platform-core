package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.tenancy.TenantAccess;
import com.brewflock.platformservice.tenancy.TenantContext;
import com.brewflock.platformservice.tenancy.internal.domain.Membership;
import com.brewflock.platformservice.tenancy.internal.domain.Tenant;
import com.brewflock.platformservice.tenancy.internal.domain.TenancyException;
import com.brewflock.platformservice.tenancy.internal.domain.TenantStatus;
import org.slf4j.MDC;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

@Service
class TenantAccessService implements TenantAccess {

    private final IdentityFacade identity;
    private final TenantTransaction transaction;
    private final TenantStore store;
    private final TenancyTelemetry telemetry;

    TenantAccessService(IdentityFacade identity, TenantTransaction transaction, TenantStore store,
                        TenancyTelemetry telemetry) {
        this.identity = identity;
        this.transaction = transaction;
        this.store = store;
        this.telemetry = telemetry;
    }

    @Override
    public <T> T read(Jwt token, UUID tenantId, String permission, Function<TenantContext, T> work) {
        return run(token, tenantId, permission, work, false);
    }

    @Override
    public <T> T change(Jwt token, UUID tenantId, String permission, Function<TenantContext, T> work) {
        return run(token, tenantId, permission, work, true);
    }

    // Membership is read from the database on every request, so revoking it takes effect on the next one
    private <T> T run(Jwt token, UUID tenantId, String permission, Function<TenantContext, T> work, boolean lock) {
        UUID userId = identity.resolve(token).userId();
        return transaction.forTenant(tenantId, () -> {
            TenantContext context = authorize(tenantId, userId, permission);
            if (lock) {
                // Only an authorised caller may take the lock. Checked again afterwards: a revocation or
                // suspension that committed while waiting for it is then seen
                store.lockTenant(tenantId);
                context = authorize(tenantId, userId, permission);
            }
            try (var ignored = MDC.putCloseable("tenant_id", tenantId.toString())) {
                return work.apply(context);
            }
        });
    }

    private TenantContext authorize(UUID tenantId, UUID userId, String permission) {
        Membership membership = store.membershipOf(tenantId, userId).filter(Membership::active)
                .orElseThrow(() -> denied("no_membership"));
        if (store.tenant(tenantId).map(Tenant::status).orElse(null) != TenantStatus.ACTIVE) {
            throw denied("tenant_inactive");
        }
        Set<String> permissions = store.permissions(membership.role());
        if (!permissions.contains(permission)) {
            throw denied("permission");
        }
        return new TenantContext(tenantId, userId, membership.id(), permissions);
    }

    // The same answer for every reason: a caller learns nothing about a tenant they are not part of
    private TenancyException denied(String reason) {
        telemetry.denied(reason);
        return new TenancyException(TenancyException.Kind.DENIED, "Access denied");
    }
}
