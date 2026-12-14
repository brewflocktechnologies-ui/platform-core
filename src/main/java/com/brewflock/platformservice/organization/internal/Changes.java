package com.brewflock.platformservice.organization.internal;

import com.brewflock.platformservice.tenancy.TenantAudit;
import com.brewflock.platformservice.tenancy.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/** Audits a change in its transaction and counts it once committed. Tags never carry ids. */
@Component
class Changes {

    private final TenantAudit audit;
    private final MeterRegistry meters;

    Changes(TenantAudit audit, MeterRegistry meters) {
        this.audit = audit;
        this.meters = meters;
    }

    void record(TenantContext context, String type, String action, UUID id, Role role) {
        record(context.tenantId(), context.userId(), type, action, id, role);
    }

    void record(UUID tenantId, UUID actor, String type, String action, UUID id, Role role) {
        audit.record(tenantId, actor, type + "." + action, type, id, role == null ? null : role.name());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                meters.counter("organization.changes", "type", type, "action", action).increment();
            }
        });
    }
}
