package com.brewflock.platformservice.authorization.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/** An active membership of an active tenant. */
@Component
class TenantAuthorizationPolicy {

    record Membership(UUID id, String roleCode, boolean tenantActive) {
    }

    private final JdbcClient jdbc;

    TenantAuthorizationPolicy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The user's active membership, whatever the state of the tenant. */
    Optional<Membership> membership(UUID userId, UUID tenantId) {
        return jdbc.sql("SELECT m.id, m.role_code, t.status FROM platform.tenant_membership m "
                        + "JOIN platform.tenant t ON t.id = m.tenant_id "
                        + "WHERE m.tenant_id = :tenant AND m.user_id = :user AND m.status = 'ACTIVE'")
                .param("tenant", tenantId).param("user", userId)
                .query((rs, i) -> new Membership(rs.getObject("id", UUID.class), rs.getString("role_code"),
                        "ACTIVE".equals(rs.getString("status")))).optional();
    }
}
