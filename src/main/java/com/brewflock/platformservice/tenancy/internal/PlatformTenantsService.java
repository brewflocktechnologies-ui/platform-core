package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.PlatformTenants;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Supplier;

@Component
class PlatformTenantsService implements PlatformTenants {

    private final TenantTransaction transaction;
    private final TenantStore store;

    PlatformTenantsService(TenantTransaction transaction, TenantStore store) {
        this.transaction = transaction;
        this.store = store;
    }

    @Override
    public <T> T change(UUID tenantId, Supplier<T> work) {
        return transaction.forTenant(tenantId, () -> {
            if (store.lockTenant(tenantId).isEmpty()) {
                throw new DomainException(DomainException.Kind.NOT_FOUND, "No such tenant");
            }
            return work.get();
        });
    }
}
