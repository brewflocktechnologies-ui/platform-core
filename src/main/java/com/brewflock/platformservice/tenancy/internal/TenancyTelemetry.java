package com.brewflock.platformservice.tenancy.internal;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Counters and log lines. Tags stay bounded: never a tenant or user id in a metric. */
@Component
class TenancyTelemetry {

    private static final Logger LOG = LoggerFactory.getLogger(TenancyTelemetry.class);

    private final MeterRegistry meters;

    TenancyTelemetry(MeterRegistry meters) {
        this.meters = meters;
    }

    void tenant(String action) {
        afterCommit(() -> {
            meters.counter("tenancy.tenant.lifecycle", "action", action).increment();
            LOG.info("Tenant {}", action);
        });
    }

    void membership(String action) {
        afterCommit(() -> {
            meters.counter("tenancy.membership.changes", "action", action).increment();
            LOG.info("Membership {}", action);
        });
    }

    // A change that fails to commit did not happen
    private static void afterCommit(Runnable report) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            report.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                report.run();
            }
        });
    }

    void denied(String reason) {
        meters.counter("tenancy.access.denied", "reason", reason).increment();
        LOG.warn("Tenant access denied: {}", reason);
    }
}
