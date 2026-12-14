package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.authorization.AuthorizationService;
import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.tenancy.TenantAccess;
import com.brewflock.platformservice.tenancy.TenantContext;
import org.slf4j.MDC;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.function.Function;

@Service
class TenantAccessService implements TenantAccess {

    private final IdentityFacade identity;
    private final TenantTransaction transaction;
    private final TenantStore store;
    private final AuthorizationService authorization;

    TenantAccessService(IdentityFacade identity, TenantTransaction transaction, TenantStore store,
                        AuthorizationService authorization) {
        this.identity = identity;
        this.transaction = transaction;
        this.store = store;
        this.authorization = authorization;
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
        var grant = authorization.requireTenant(userId, tenantId, permission);
        return new TenantContext(tenantId, userId, grant.membershipId(), grant.permissions());
    }
}
