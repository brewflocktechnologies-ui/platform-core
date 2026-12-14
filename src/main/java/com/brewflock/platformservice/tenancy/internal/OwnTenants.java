package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.tenancy.internal.domain.MemberRole;
import com.brewflock.platformservice.tenancy.internal.domain.TenantStatus;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class OwnTenants {

    public record Item(UUID tenantId, String tenantKey, String name, TenantStatus status, MemberRole role) {
    }

    private final TenantTransaction transaction;
    private final TenantStore store;

    OwnTenants(TenantTransaction transaction, TenantStore store) {
        this.transaction = transaction;
        this.store = store;
    }

    public TenantMembers.Page<Item> of(UUID userId, int page, int size) {
        return transaction.forUser(userId, () -> new TenantMembers.Page<>(
                store.ownTenants(userId, size, (long) page * size).stream()
                        .map(own -> new Item(own.tenantId(), own.tenantKey(), own.name(), own.status(), own.role()))
                        .toList(),
                page, size, store.ownTenantCount(userId)));
    }
}
