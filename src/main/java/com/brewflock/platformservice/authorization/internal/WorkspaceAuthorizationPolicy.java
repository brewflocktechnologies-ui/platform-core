package com.brewflock.platformservice.authorization.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/** The user's explicit role in a workspace, while the membership is active. */
@Component
class WorkspaceAuthorizationPolicy {

    private final JdbcClient jdbc;

    WorkspaceAuthorizationPolicy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<String> role(UUID userId, UUID tenantId, UUID workspaceId) {
        return jdbc.sql("SELECT role_code FROM platform.workspace_membership "
                        + "WHERE tenant_id = :tenant AND workspace_id = :workspace AND user_id = :user "
                        + "AND status = 'ACTIVE'")
                .param("tenant", tenantId).param("workspace", workspaceId).param("user", userId)
                .query(String.class).optional();
    }
}
