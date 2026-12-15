package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.tenancy.TenantWork;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Sets what row-level security reads. The settings are local to the transaction, so a pooled connection
 * carries nothing to its next user.
 */
@Component
class TenantTransaction implements TenantWork {

    private final TransactionTemplate transaction;
    private final JdbcClient jdbc;

    TenantTransaction(PlatformTransactionManager transactions, JdbcClient jdbc) {
        this.transaction = new TransactionTemplate(transactions);
        this.jdbc = jdbc;
    }

    @Override
    public <T> T run(UUID tenantId, Supplier<T> work) {
        return forTenant(tenantId, () -> {
            try (var ignored = MDC.putCloseable("tenant_id", tenantId.toString())) {
                return work.get();
            }
        });
    }

    @Override
    public boolean active() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM platform.tenant "
                        + "WHERE id = NULLIF(current_setting('app.tenant_id', true), '')::uuid AND status = 'ACTIVE')")
                .query(Boolean.class).single();
    }

    <T> T forTenant(UUID tenantId, Supplier<T> work) {
        return ownTransaction(() -> {
            useTenant(tenantId);
            return work.get();
        });
    }

    /** No tenant: row-level security then shows only this user's own memberships and tenants. */
    <T> T forUser(UUID userId, Supplier<T> work) {
        return ownTransaction(() -> {
            useUser(userId);
            return work.get();
        });
    }

    /**
     * No tenant, but the platform-admin setting: row-level security then lets this transaction read the tenant
     * registry across tenants. Only the registry tables have a policy for it, and it never writes. The caller
     * must already have verified the platform-admin role (SecurityConfig).
     */
    <T> T forPlatformAdmin(Supplier<T> work) {
        return ownTransaction(() -> {
            jdbc.sql("SELECT set_config('app.platform_admin', 'on', true)").query(String.class).single();
            return work.get();
        });
    }

    // Never nested: an inner tenant would stay set for the rest of the outer transaction
    private <T> T ownTransaction(Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A tenant transaction cannot run inside another transaction");
        }
        return transaction.execute(status -> work.get());
    }

    void useTenant(UUID tenantId) {
        set("app.tenant_id", tenantId);
    }

    void useUser(UUID userId) {
        set("app.user_id", userId);
    }

    private void set(String name, UUID value) {
        jdbc.sql("SELECT set_config(:name, :value, true)")
                .param("name", name).param("value", value.toString())
                .query(String.class).single();
    }
}
