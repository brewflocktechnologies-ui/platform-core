package com.brewflock.platformservice.entitlement.internal;

import com.brewflock.platformservice.entitlement.Capability;
import com.brewflock.platformservice.entitlement.EntitlementService;
import com.brewflock.platformservice.entitlement.Entitlements;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.EnumSet;
import java.util.UUID;

@Service
class PostgresEntitlementService implements EntitlementService {

    static final String DEFAULT_PLAN = "STARTER";

    private record Subscription(String plan, String status, boolean current) {
    }

    private final JdbcClient jdbc;

    PostgresEntitlementService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Entitlements of(UUID tenantId) {
        Subscription subscription = subscription(tenantId);
        var capabilities = EnumSet.noneOf(Capability.class);
        if (subscription.current()) {
            // The plan's capabilities; a tenant override wins either way
            jdbc.sql("SELECT c.code FROM platform.capability c "
                            + "LEFT JOIN platform.tenant_capability_override o "
                            + "  ON o.capability_id = c.id AND o.tenant_id = :tenant "
                            + "LEFT JOIN (platform.plan_capability pc JOIN platform.plan p ON p.id = pc.plan_id "
                            + "  JOIN platform.product pr ON pr.id = p.product_id AND pr.code = 'SUPPORT') "
                            + "  ON pc.capability_id = c.id AND p.code = :plan "
                            + "WHERE coalesce(o.enabled, pc.enabled, false)")
                    .param("tenant", tenantId).param("plan", subscription.plan())
                    .query(String.class).list()
                    .forEach(code -> Capability.of(code).ifPresent(capabilities::add));
        }
        return new Entitlements(subscription.plan(), subscription.status(), subscription.current(), capabilities);
    }

    // The one running subscription if there is one, else the latest ended one
    private Subscription subscription(UUID tenantId) {
        return jdbc.sql("SELECT p.code, s.status, "
                        + "s.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE') AND s.starts_at <= now() "
                        + "  AND (s.ends_at IS NULL OR s.ends_at > now()) AS current "
                        + "FROM platform.subscription s JOIN platform.plan p ON p.id = s.plan_id "
                        + "JOIN platform.product pr ON pr.id = s.product_id AND pr.code = 'SUPPORT' "
                        + "WHERE s.tenant_id = :tenant "
                        + "ORDER BY (s.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')) DESC, s.created_at DESC LIMIT 1")
                .param("tenant", tenantId)
                .query((rs, i) -> new Subscription(rs.getString("code"), rs.getString("status"),
                        rs.getBoolean("current")))
                .optional()
                .orElseGet(() -> new Subscription(DEFAULT_PLAN, "ACTIVE", true));
    }
}
