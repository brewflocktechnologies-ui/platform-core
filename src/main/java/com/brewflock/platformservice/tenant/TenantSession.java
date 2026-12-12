package com.brewflock.platformservice.tenant;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/**
 * Tells PostgreSQL which tenant the current transaction acts for. Every chat table has forced
 * row-level security keyed on the setting app.tenant_id: without it no row is visible and every
 * insert is rejected.
 *
 * The setting is transaction-local (third argument of set_config), so it never leaks to the next
 * user of a pooled connection. Call {@link #apply} first in every transactional service method.
 */
@Component
public class TenantSession {
    private final EntityManager entityManager;

    public TenantSession(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public void apply(UUID tenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("TenantSession.apply must be called inside a transaction");
        }
        entityManager.createNativeQuery("select set_config('app.tenant_id', :tenantId, true)")
                .setParameter("tenantId", tenantId.toString())
                .getSingleResult();
    }
}
