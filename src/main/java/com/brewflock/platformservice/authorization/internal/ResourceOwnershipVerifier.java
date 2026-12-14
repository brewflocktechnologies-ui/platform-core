package com.brewflock.platformservice.authorization.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/** A resource counts only when it belongs to the tenant: ids from a request are never trusted alone. */
@Component
class ResourceOwnershipVerifier {

    record Organization(UUID id, boolean active) {
    }

    record Workspace(UUID id, UUID organizationId, boolean active) {
    }

    private final JdbcClient jdbc;

    ResourceOwnershipVerifier(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Organization> organization(UUID tenantId, UUID id) {
        return jdbc.sql("SELECT status FROM platform.organization WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenantId).param("id", id)
                .query((rs, i) -> new Organization(id, "ACTIVE".equals(rs.getString("status")))).optional();
    }

    Optional<Workspace> workspace(UUID tenantId, UUID id) {
        return jdbc.sql("SELECT organization_id, status FROM platform.workspace WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenantId).param("id", id)
                .query((rs, i) -> new Workspace(id, rs.getObject("organization_id", UUID.class),
                        "ACTIVE".equals(rs.getString("status")))).optional();
    }
}
