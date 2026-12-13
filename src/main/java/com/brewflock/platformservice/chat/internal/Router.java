package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AgentAssignmentService;
import com.brewflock.platformservice.tenant.TenantSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

/**
 * Assigns waiting conversations to agents. A periodic sweep covers every trigger (new conversation,
 * agent online, capacity freed, restart) with one mechanism, and any number of instances may run it.
 */
@Component
class Router {
    private static final Logger log = LoggerFactory.getLogger(Router.class);
    // ponytail: polls every tenant each pass; wake on events or LISTEN/NOTIFY when tenants are many
    private static final int BATCH = 100;

    private final ChatStore store;
    private final TenantSession tenantSession;
    private final AgentAssignmentService assignments;
    private final TransactionTemplate tx;

    Router(ChatStore store, TenantSession tenantSession, AgentAssignmentService assignments,
           PlatformTransactionManager transactionManager) {
        this.store = store;
        this.tenantSession = tenantSession;
        this.assignments = assignments;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${app.chat.routing-delay-ms:1000}")
    void sweep() {
        for (UUID tenant : store.activeTenants()) {
            try {
                route(tenant);
            } catch (RuntimeException e) {
                log.warn("Routing failed for tenant {}", tenant, e);
            }
        }
    }

    /** @return how many conversations were assigned */
    int route(UUID tenant) {
        List<UUID> waiting = tx.execute(status -> {
            tenantSession.apply(tenant);
            store.releaseExpiredReservations(tenant);
            return store.findRoutable(tenant, BATCH);
        });
        int assigned = 0;
        // One transaction per conversation: a failure or a full inbox never holds up the others
        for (UUID conversation : waiting) {
            try {
                assigned += tx.execute(status -> {
                    tenantSession.apply(tenant);
                    if (!store.tryLockConversation(tenant, conversation)) {
                        return 0;
                    }
                    return assignments.autoAssign(tenant, conversation).isPresent() ? 1 : 0;
                });
            } catch (RuntimeException e) {
                log.warn("Could not route conversation {} of tenant {}", conversation, tenant, e);
            }
        }
        return assigned;
    }
}
