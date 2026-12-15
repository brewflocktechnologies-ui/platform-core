package com.brewflock.platformservice.feature;

import com.brewflock.platformservice.entitlement.Capability;

import java.util.UUID;

/** Effective access for work already inside a tenant's transaction, whoever is calling. */
public interface TenantCapabilities {

    /** Entitled and rolled out. It reads under row-level security: call it in the tenant's transaction. */
    boolean allows(UUID tenantId, Capability capability);
}
