package com.brewflock.platformservice.designsystem.internal;

import com.brewflock.platformservice.tenancy.IdempotencyKeys;
import com.brewflock.platformservice.tenancy.TenantAudit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Published versions of a design system. A version never changes (the table has no UPDATE); publishing inserts it
 * and moves the pointer, and rolling back only moves the pointer. The artifacts are kept byte for byte: the Studio
 * compiles them, this module does not look inside beyond "is it JSON".
 */
@Service
class VersionService {

    private static final int MAX_ARTIFACT_BYTES = 1_048_576;
    private static final int MAX_INPUT_BYTES = 262_144;

    record Publish(String version, String canonicalVersion, String reason, String label, String extendsSystem,
                   Map<String, Object> input, String tokensCss, String tokensJson, String manifestJson,
                   List<String> fonts) {
    }

    record Summary(String version, String canonicalVersion, String reason, String label, String extendsSystem,
                   Instant publishedAt, boolean current) {
    }

    record Full(String version, String canonicalVersion, String reason, String label, String extendsSystem,
                Instant publishedAt, boolean current, Map<String, Object> input, String tokensCss,
                String tokensJson, String manifestJson) {
    }

    private static final String SUMMARY = "v.version, v.canonical_version, v.reason, v.label, v.extends_system, "
            + "v.published_at, (s.current_version = v.version) AS current";
    private static final String FROM = " FROM platform.design_system_version v JOIN platform.design_system s "
            + "ON s.tenant_id = v.tenant_id AND s.id = v.design_system_id ";

    private final DesignSystemService gate;
    private final TenantAudit audit;
    private final IdempotencyKeys idempotency;
    private final FontService fonts;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    VersionService(DesignSystemService gate, TenantAudit audit, IdempotencyKeys idempotency, FontService fonts,
                   JdbcClient jdbc, JsonMapper json) {
        this.fonts = fonts;
        this.gate = gate;
        this.audit = audit;
        this.idempotency = idempotency;
        this.jdbc = jdbc;
        this.json = json;
    }

    List<Summary> list(Jwt token, UUID tenantId, String systemId) {
        return gate.read(token, tenantId, context -> {
            requireSystem(tenantId, systemId);
            return jdbc.sql("SELECT " + SUMMARY + FROM + "WHERE s.tenant_id = :tenant AND s.system_id = :id "
                            + "ORDER BY v.published_at DESC, v.id DESC")
                    .param("tenant", tenantId).param("id", systemId).query((rs, i) -> summary(rs)).list();
        });
    }

    Full get(Jwt token, UUID tenantId, String systemId, String version) {
        return gate.read(token, tenantId, context -> {
            requireSystem(tenantId, systemId);
            return full(tenantId, systemId, version).orElseThrow(DesignSystemError.VERSION_NOT_FOUND::refuse);
        });
    }

    /** Publishes under the tenant lock: insert the version, move the pointer, open the public directory row. */
    Full publish(Jwt token, UUID tenantId, String systemId, Publish request, String idempotencyKey) {
        if (idempotencyKey != null && (idempotencyKey.length() < 8 || idempotencyKey.length() > 128)) {
            throw DesignSystemError.BAD_IDEMPOTENCY_KEY.refuse();
        }
        String inputText = checked(request);
        return gate.change(token, tenantId, context -> {
            UUID systemRow = requireSystem(tenantId, systemId);
            UUID versionId = UUID.randomUUID();
            if (idempotencyKey != null) {
                Optional<UUID> earlier = idempotency.claim(context.userId(), idempotencyKey,
                        "publish:" + systemId + ":" + request.version() + ":" + digest(request, inputText), versionId);
                if (earlier.isPresent()) {
                    return byId(tenantId, earlier.get()).orElseThrow(DesignSystemError.VERSION_NOT_FOUND::refuse);
                }
            }
            if (jdbc.sql("SELECT count(*) FROM platform.design_system_version "
                            + "WHERE tenant_id = :tenant AND design_system_id = :sid AND version = :version")
                    .param("tenant", tenantId).param("sid", systemRow).param("version", request.version())
                    .query(Integer.class).single() > 0) {
                throw DesignSystemError.VERSION_EXISTS.refuse();
            }
            jdbc.sql("INSERT INTO platform.design_system_version (id, tenant_id, design_system_id, version, "
                            + "canonical_version, reason, label, extends_system, input, tokens_css, tokens_json, "
                            + "manifest_json, created_by) VALUES (:id, :tenant, :sid, :version, :canonical, :reason, "
                            + ":label, :extends, :input, :css, :tokens, :manifest, :actor)")
                    .param("id", versionId).param("tenant", tenantId).param("sid", systemRow)
                    .param("version", request.version()).param("canonical", request.canonicalVersion())
                    .param("reason", request.reason()).param("label", request.label())
                    .param("extends", request.extendsSystem()).param("input", inputText)
                    .param("css", request.tokensCss()).param("tokens", request.tokensJson())
                    .param("manifest", request.manifestJson()).param("actor", context.userId().toString()).update();
            fonts.publish(tenantId, request.fonts());
            moveTo(tenantId, context.userId(), systemId, systemRow, request.version());
            audit.record(tenantId, context.userId(), "design_system.published", "design_system", systemRow, null);
            return full(tenantId, systemId, request.version()).orElseThrow();
        });
    }

    /** Rollback (or roll forward): only the pointer moves. */
    Full setCurrent(Jwt token, UUID tenantId, String systemId, String version) {
        return gate.change(token, tenantId, context -> {
            UUID systemRow = requireSystem(tenantId, systemId);
            if (full(tenantId, systemId, version).isEmpty()) {
                throw DesignSystemError.VERSION_UNPUBLISHED.refuse();
            }
            moveTo(tenantId, context.userId(), systemId, systemRow, version);
            audit.record(tenantId, context.userId(), "design_system.current_changed", "design_system", systemRow, null);
            return full(tenantId, systemId, version).orElseThrow();
        });
    }

    private void moveTo(UUID tenantId, UUID actor, String systemId, UUID systemRow, String version) {
        jdbc.sql("UPDATE platform.design_system SET current_version = :version, updated_at = now(), "
                        + "updated_by = :actor WHERE tenant_id = :tenant AND id = :sid")
                .param("version", version).param("actor", actor.toString()).param("tenant", tenantId)
                .param("sid", systemRow).update();
        jdbc.sql("UPDATE platform.design_system_directory SET published = true "
                        + "WHERE tenant_id = :tenant AND system_id = :id")
                .param("tenant", tenantId).param("id", systemId).update();
    }

    private UUID requireSystem(UUID tenantId, String systemId) {
        return jdbc.sql("SELECT id FROM platform.design_system WHERE tenant_id = :tenant AND system_id = :id "
                        + "AND deleted_at IS NULL")
                .param("tenant", tenantId).param("id", systemId).query(UUID.class).optional()
                .orElseThrow(DesignSystemError.NOT_FOUND::refuse);
    }

    private Optional<Full> full(UUID tenantId, String systemId, String version) {
        return jdbc.sql("SELECT " + SUMMARY + ", v.input, v.tokens_css, v.tokens_json, v.manifest_json" + FROM
                        + "WHERE s.tenant_id = :tenant AND s.system_id = :id AND v.version = :version")
                .param("tenant", tenantId).param("id", systemId).param("version", version)
                .query((rs, i) -> full(rs)).optional();
    }

    private Optional<Full> byId(UUID tenantId, UUID versionId) {
        return jdbc.sql("SELECT " + SUMMARY + ", v.input, v.tokens_css, v.tokens_json, v.manifest_json" + FROM
                        + "WHERE v.tenant_id = :tenant AND v.id = :vid")
                .param("tenant", tenantId).param("vid", versionId).query((rs, i) -> full(rs)).optional();
    }

    // The checks the database repeats as constraints, so a caller gets a problem and not a constraint error
    private String checked(Publish request) {
        String inputText = json.writeValueAsString(request.input());
        if (bytes(inputText) > MAX_INPUT_BYTES || bytes(request.tokensCss()) > MAX_ARTIFACT_BYTES
                || bytes(request.tokensJson()) > MAX_ARTIFACT_BYTES
                || bytes(request.manifestJson()) > MAX_ARTIFACT_BYTES) {
            throw DesignSystemError.ARTIFACT_TOO_LARGE.refuse();
        }
        try {
            json.readTree(request.tokensJson());
            if (!json.readTree(request.manifestJson()).isObject()) {
                throw DesignSystemError.ARTIFACT_INVALID.refuse();
            }
        } catch (JacksonException e) {
            throw DesignSystemError.ARTIFACT_INVALID.refuse();
        }
        return inputText;
    }

    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String digest(Publish request, String inputText) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            for (String part : new String[]{request.canonicalVersion(), request.reason(), request.label(),
                    String.valueOf(request.extendsSystem()), inputText, request.tokensCss(), request.tokensJson(),
                    request.manifestJson(), String.join(",", request.fonts())}) {
                sha.update(part.getBytes(StandardCharsets.UTF_8));
                sha.update((byte) 0);
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Summary summary(ResultSet rs) throws SQLException {
        return new Summary(rs.getString("version"), rs.getString("canonical_version"), rs.getString("reason"),
                rs.getString("label"), rs.getString("extends_system"), instant(rs), rs.getBoolean("current"));
    }

    private Full full(ResultSet rs) throws SQLException {
        return new Full(rs.getString("version"), rs.getString("canonical_version"), rs.getString("reason"),
                rs.getString("label"), rs.getString("extends_system"), instant(rs), rs.getBoolean("current"),
                json.readValue(rs.getString("input"), new TypeReference<Map<String, Object>>() {
                }), rs.getString("tokens_css"), rs.getString("tokens_json"), rs.getString("manifest_json"));
    }

    private static Instant instant(ResultSet rs) throws SQLException {
        OffsetDateTime value = rs.getObject("published_at", OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
