package com.brewflock.platformservice.tenancy;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Work on a tenant by a platform administrator, who is not one of its members. The caller's authority must
 * already have been checked (SecurityConfig: the platform-admin role). Refuses an unknown tenant.
 */
public interface PlatformTenants {

    /** One transaction with the tenant's row-level security setting and its row locked. */
    <T> T change(UUID tenantId, Supplier<T> work);
}
