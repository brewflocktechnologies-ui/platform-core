package com.brewflock.platformservice.entitlement;

import java.util.UUID;

public interface EntitlementService {

    /**
     * Call inside the tenant's transaction: it reads under row-level security. A tenant that never had a
     * subscription is on Starter. A failed lookup throws; it never grants anything.
     */
    Entitlements of(UUID tenantId);
}
