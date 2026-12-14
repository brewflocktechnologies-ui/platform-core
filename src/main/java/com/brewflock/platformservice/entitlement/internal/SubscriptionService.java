package com.brewflock.platformservice.entitlement.internal;

import com.brewflock.platformservice.entitlement.EntitlementService;
import com.brewflock.platformservice.entitlement.Entitlements;
import com.brewflock.platformservice.tenancy.PlatformTenants;
import com.brewflock.platformservice.tenancy.TenantAudit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** A platform administrator sets a tenant's plan. There is no billing: this is the only way in. */
@Service
class SubscriptionService {

    enum Plan { STARTER, PROFESSIONAL, ENTERPRISE }

    enum Status { TRIAL, ACTIVE, PAST_DUE, CANCELLED, EXPIRED }

    private static final Logger LOG = LoggerFactory.getLogger(SubscriptionService.class);

    private final PlatformTenants tenants;
    private final EntitlementService entitlements;
    private final TenantAudit audit;
    private final JdbcClient jdbc;

    SubscriptionService(PlatformTenants tenants, EntitlementService entitlements, TenantAudit audit,
                        JdbcClient jdbc) {
        this.tenants = tenants;
        this.entitlements = entitlements;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    Entitlements get(UUID tenantId) {
        return tenants.change(tenantId, () -> entitlements.of(tenantId));
    }

    // The running subscription is changed in place; after an ended one a new row starts
    Entitlements set(UUID actor, UUID tenantId, Plan plan, Status status) {
        return tenants.change(tenantId, () -> {
            var running = jdbc.sql("SELECT id FROM platform.subscription "
                            + "WHERE tenant_id = :tenant AND status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')")
                    .param("tenant", tenantId).query(UUID.class).optional();
            UUID id = running.map(existing -> {
                jdbc.sql("UPDATE platform.subscription SET status = :status, updated_by = :actor, "
                                // Renewing a subscription that had run out clears its end
                                + "ends_at = CASE WHEN ends_at <= now() THEN NULL ELSE ends_at END, "
                                + "plan_id = (SELECT p.id FROM platform.plan p JOIN platform.product pr "
                                + "  ON pr.id = p.product_id AND pr.code = 'SUPPORT' WHERE p.code = :plan) "
                                + "WHERE tenant_id = :tenant AND id = :id")
                        .param("status", status.name()).param("actor", actor.toString()).param("plan", plan.name())
                        .param("tenant", tenantId).param("id", existing).update();
                return existing;
            }).orElseGet(() -> jdbc.sql("INSERT INTO platform.subscription "
                            + "(tenant_id, product_id, plan_id, status, created_by, updated_by) "
                            + "SELECT :tenant, pr.id, p.id, :status, :actor, :actor FROM platform.plan p "
                            + "JOIN platform.product pr ON pr.id = p.product_id AND pr.code = 'SUPPORT' "
                            + "WHERE p.code = :plan RETURNING id")
                    .param("tenant", tenantId).param("status", status.name()).param("actor", actor.toString())
                    .param("plan", plan.name()).query(UUID.class).single());
            audit.recordValue(tenantId, actor, "subscription.changed", "subscription", id,
                    plan.name() + " " + status.name());
            LOG.info("Subscription changed");
            return entitlements.of(tenantId);
        });
    }
}
