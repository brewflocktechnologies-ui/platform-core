package com.brewflock.platformservice.tenancy;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Work inside a tenant for callers who are not its members: chat customers and background workers. It checks
 * nothing. The tenant id must come from a database row, or from a credential that the work then looks up under
 * row-level security, so that a forged id finds nothing. Staff requests go through {@link TenantAccess}.
 */
public interface TenantWork {

    /** One transaction with PostgreSQL's tenant setting applied; never inside another transaction. */
    <T> T run(UUID tenantId, Supplier<T> work);

    /** Whether the tenant of the current transaction exists and is active. */
    boolean active();
}
