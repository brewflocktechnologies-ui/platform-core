package com.brewflock.platformservice.authorization.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Set;

/** What a role may do is data: platform.role_permission. */
@Component
class RolePermissionEvaluator {

    private final JdbcClient jdbc;

    RolePermissionEvaluator(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Set<String> permissions(String roleCode) {
        return Set.copyOf(jdbc.sql("SELECT permission_code FROM platform.role_permission WHERE role_code = :role")
                .param("role", roleCode).query(String.class).list());
    }
}
