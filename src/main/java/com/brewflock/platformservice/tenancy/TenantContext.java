package com.brewflock.platformservice.tenancy;

import java.util.Set;
import java.util.UUID;

/** Who is acting in which tenant, verified against the database for this request. */
public record TenantContext(UUID tenantId, UUID userId, UUID membershipId, Set<String> permissions) {

    public TenantContext {
        permissions = Set.copyOf(permissions);
    }

    public boolean may(String permission) {
        return permissions.contains(permission);
    }
}
