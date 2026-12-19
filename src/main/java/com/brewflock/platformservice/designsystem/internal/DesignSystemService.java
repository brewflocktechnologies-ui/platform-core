package com.brewflock.platformservice.designsystem.internal;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.entitlement.Capability;
import com.brewflock.platformservice.feature.TenantCapabilities;
import com.brewflock.platformservice.tenancy.TenantAccess;
import com.brewflock.platformservice.tenancy.TenantAudit;
import com.brewflock.platformservice.tenancy.TenantContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The design systems of one tenant. Every use case is one tenant transaction (the tenant row is locked for changes);
 * removal is soft because the application role may not delete. The compiled artifacts are the Studio's job:
 * this module keeps what it is given.
 */
@Service
class DesignSystemService {

    private static final Pattern ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*(--[a-z0-9]+(-[a-z0-9]+)*)?");
    private static final int MAX_DRAFT_BYTES = 262_144;

    record Design(String systemId, boolean isDefault, String label, String currentVersion, Instant draftUpdatedAt,
                  Instant updatedAt) {
    }

    record Draft(Map<String, Object> input, Instant updatedAt) {
    }

    private static final String COLUMNS = "system_id, is_default, label, current_version, draft_updated_at, updated_at";

    private final TenantAccess tenants;
    private final TenantCapabilities capabilities;
    private final TenantAudit audit;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    DesignSystemService(TenantAccess tenants, TenantCapabilities capabilities, TenantAudit audit, JdbcClient jdbc,
                        JsonMapper json) {
        this.tenants = tenants;
        this.capabilities = capabilities;
        this.audit = audit;
        this.jdbc = jdbc;
        this.json = json;
    }

    List<Design> list(Jwt token, UUID tenantId) {
        return read(token, tenantId, context -> jdbc.sql("SELECT " + COLUMNS + " FROM platform.design_system "
                        + "WHERE tenant_id = :tenant AND deleted_at IS NULL ORDER BY is_default DESC, system_id")
                .param("tenant", tenantId).query((rs, i) -> system(rs)).list());
    }

    Design create(Jwt token, UUID tenantId, String systemId, String label) {
        return change(token, tenantId, context -> {
            String tenantKey = jdbc.sql("SELECT tenant_key FROM platform.tenant WHERE id = :tenant")
                    .param("tenant", tenantId).query(String.class).single();
            if (systemId.length() > 64 || !ID.matcher(systemId).matches()
                    || !(systemId.equals(tenantKey) || systemId.startsWith(tenantKey + "--"))) {
                throw DesignSystemError.INVALID_ID.refuse();
            }
            String actor = context.userId().toString();
            var existing = jdbc.sql("SELECT id, deleted_at FROM platform.design_system "
                            + "WHERE tenant_id = :tenant AND system_id = :id")
                    .param("tenant", tenantId).param("id", systemId)
                    .query((rs, i) -> new Existing(rs.getObject("id", UUID.class),
                            rs.getObject("deleted_at", OffsetDateTime.class) != null)).optional();
            UUID id;
            if (existing.isPresent()) {
                if (!existing.get().removed()) {
                    throw DesignSystemError.EXISTS.refuse();
                }
                // Creating a removed id again restores it, with its versions: the slug stayed reserved
                id = existing.get().id();
                jdbc.sql("UPDATE platform.design_system SET deleted_at = NULL, label = :label, updated_at = now(), "
                                + "updated_by = :actor WHERE tenant_id = :tenant AND id = :sid")
                        .param("label", label).param("actor", actor).param("tenant", tenantId).param("sid", id)
                        .update();
                jdbc.sql("UPDATE platform.design_system_directory d SET published = (s.current_version IS NOT NULL) "
                                + "FROM platform.design_system s WHERE s.tenant_id = :tenant AND s.id = :sid "
                                + "AND d.tenant_id = s.tenant_id AND d.system_id = s.system_id")
                        .param("tenant", tenantId).param("sid", id).update();
            } else {
                id = jdbc.sql("INSERT INTO platform.design_system (tenant_id, system_id, is_default, label, "
                                + "created_by, updated_by) VALUES (:tenant, :id, :dflt, :label, :actor, :actor) "
                                + "RETURNING id")
                        .param("tenant", tenantId).param("id", systemId).param("dflt", !systemId.contains("--"))
                        .param("label", label).param("actor", actor).query(UUID.class).single();
                jdbc.sql("INSERT INTO platform.design_system_directory (system_id, tenant_id, tenant_key, published) "
                                + "VALUES (:id, :tenant, :key, false)")
                        .param("id", systemId).param("tenant", tenantId).param("key", tenantKey).update();
            }
            audit.record(tenantId, context.userId(), "design_system.created", "design_system", id, null);
            return one(tenantId, systemId);
        });
    }

    Design rename(Jwt token, UUID tenantId, String systemId, String label) {
        return change(token, tenantId, context -> {
            UUID id = jdbc.sql("UPDATE platform.design_system SET label = :label, updated_at = now(), "
                            + "updated_by = :actor WHERE tenant_id = :tenant AND system_id = :id "
                            + "AND deleted_at IS NULL RETURNING id")
                    .param("label", label).param("actor", context.userId().toString())
                    .param("tenant", tenantId).param("id", systemId).query(UUID.class).optional()
                    .orElseThrow(DesignSystemError.NOT_FOUND::refuse);
            audit.record(tenantId, context.userId(), "design_system.renamed", "design_system", id, null);
            return one(tenantId, systemId);
        });
    }

    /** Soft removal: the row, its versions and its slug stay; nothing public is served for it any more. */
    void remove(Jwt token, UUID tenantId, String systemId, String confirm) {
        if (!systemId.equals(confirm)) {
            throw DesignSystemError.CONFIRM.refuse();
        }
        change(token, tenantId, context -> {
            UUID id = jdbc.sql("UPDATE platform.design_system SET deleted_at = now(), updated_at = now(), "
                            + "updated_by = :actor WHERE tenant_id = :tenant AND system_id = :id "
                            + "AND deleted_at IS NULL RETURNING id")
                    .param("actor", context.userId().toString()).param("tenant", tenantId).param("id", systemId)
                    .query(UUID.class).optional().orElseThrow(DesignSystemError.NOT_FOUND::refuse);
            jdbc.sql("UPDATE platform.design_system_directory SET published = false "
                            + "WHERE tenant_id = :tenant AND system_id = :id")
                    .param("tenant", tenantId).param("id", systemId).update();
            audit.record(tenantId, context.userId(), "design_system.removed", "design_system", id, null);
            return null;
        });
    }

    Draft draft(Jwt token, UUID tenantId, String systemId) {
        return read(token, tenantId, context -> jdbc.sql("SELECT draft_input, draft_updated_at "
                        + "FROM platform.design_system WHERE tenant_id = :tenant AND system_id = :id "
                        + "AND deleted_at IS NULL")
                .param("tenant", tenantId).param("id", systemId).query((rs, i) -> draft(rs)).optional()
                .orElseThrow(DesignSystemError.NOT_FOUND::refuse));
    }

    Draft saveDraft(Jwt token, UUID tenantId, String systemId, Map<String, Object> input) {
        String text = json.writeValueAsString(input);
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_DRAFT_BYTES) {
            throw DesignSystemError.DRAFT_TOO_LARGE.refuse();
        }
        return change(token, tenantId, context -> jdbc.sql("UPDATE platform.design_system SET draft_input = :input, "
                        + "draft_updated_at = now(), updated_at = now(), updated_by = :actor "
                        + "WHERE tenant_id = :tenant AND system_id = :id AND deleted_at IS NULL "
                        + "RETURNING draft_input, draft_updated_at")
                .param("input", text).param("actor", context.userId().toString())
                .param("tenant", tenantId).param("id", systemId).query((rs, i) -> draft(rs)).optional()
                .orElseThrow(DesignSystemError.NOT_FOUND::refuse));
    }

    private record Existing(UUID id, boolean removed) {
    }

    private Design one(UUID tenantId, String systemId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM platform.design_system "
                        + "WHERE tenant_id = :tenant AND system_id = :id AND deleted_at IS NULL")
                .param("tenant", tenantId).param("id", systemId).query((rs, i) -> system(rs)).single();
    }

    private <T> T read(Jwt token, UUID tenantId, Function<TenantContext, T> work) {
        return tenants.read(token, tenantId, Permissions.TENANT_READ, context -> available(tenantId, work, context));
    }

    private <T> T change(Jwt token, UUID tenantId, Function<TenantContext, T> work) {
        return tenants.change(token, tenantId, Permissions.DESIGN_MANAGE, context -> available(tenantId, work, context));
    }

    // Entitled and rolled out, as well as permitted: a flag never grants what the plan does not include
    private <T> T available(UUID tenantId, Function<TenantContext, T> work, TenantContext context) {
        if (!capabilities.allows(tenantId, Capability.DESIGN_STUDIO)) {
            throw DesignSystemError.NOT_AVAILABLE.refuse();
        }
        return work.apply(context);
    }

    private static Design system(ResultSet rs) throws SQLException {
        return new Design(rs.getString("system_id"), rs.getBoolean("is_default"), rs.getString("label"),
                rs.getString("current_version"), instant(rs, "draft_updated_at"), instant(rs, "updated_at"));
    }

    private Draft draft(ResultSet rs) throws SQLException {
        String input = rs.getString("draft_input");
        return new Draft(input == null ? null : json.readValue(input, new TypeReference<Map<String, Object>>() {
        }), instant(rs, "draft_updated_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
