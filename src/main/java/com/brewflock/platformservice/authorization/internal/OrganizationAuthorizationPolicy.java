package com.brewflock.platformservice.authorization.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/** The user's role in an organization, while the membership is active. */
@Component
class OrganizationAuthorizationPolicy {

    private final JdbcClient jdbc;

    OrganizationAuthorizationPolicy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<String> role(UUID userId, UUID tenantId, UUID organizationId) {
        return jdbc.sql("SELECT role_code FROM platform.organization_membership "
                        + "WHERE tenant_id = :tenant AND organization_id = :organization AND user_id = :user "
                        + "AND status = 'ACTIVE'")
                .param("tenant", tenantId).param("organization", organizationId).param("user", userId)
                .query(String.class).optional();
    }
}
