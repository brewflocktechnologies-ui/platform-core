package com.brewflock.platformservice.designsystem.internal;

import com.brewflock.platformservice.tenancy.TenantAudit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A tenant's WOFF2 files. One row per file (by SHA-256): uploaded as a draft, public once a published version
 * names it. A published font is never removed, because published manifests point at it. The hash is computed
 * here, never taken from the caller.
 */
@Service
class FontService {

    static final int MAX_BYTES = 2_097_152;
    private static final int MAX_FILES = 10;
    private static final long MAX_TOTAL = 10L * 1_048_576;

    record Font(String sha256, int sizeBytes, boolean published) {
    }

    private final DesignSystemService gate;
    private final TenantAudit audit;
    private final JdbcClient jdbc;

    FontService(DesignSystemService gate, TenantAudit audit, JdbcClient jdbc) {
        this.gate = gate;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** Stores the file as a draft. The same bytes again change nothing (a removed file comes back). */
    Font upload(Jwt token, UUID tenantId, byte[] bytes) {
        if (bytes.length > MAX_BYTES) {
            throw DesignSystemError.FONT_TOO_LARGE.refuse();
        }
        if (bytes.length < 4 || bytes[0] != 'w' || bytes[1] != 'O' || bytes[2] != 'F' || bytes[3] != '2') {
            throw DesignSystemError.FONT_INVALID.refuse();
        }
        String sha = sha256(bytes);
        return gate.change(token, tenantId, context -> {
            record Existing(UUID id, boolean removed, boolean published) {
            }
            Optional<Existing> existing = jdbc.sql("SELECT id, deleted_at IS NOT NULL AS removed, "
                            + "published_at IS NOT NULL AS published FROM platform.design_system_font "
                            + "WHERE tenant_id = :tenant AND sha256 = :sha")
                    .param("tenant", tenantId).param("sha", sha)
                    .query((rs, i) -> new Existing(rs.getObject("id", UUID.class), rs.getBoolean("removed"),
                            rs.getBoolean("published"))).optional();
            if (existing.isPresent() && !existing.get().removed()) {
                return new Font(sha, bytes.length, existing.get().published());
            }
            var held = jdbc.sql("SELECT count(*) AS files, coalesce(sum(size_bytes), 0) AS total "
                            + "FROM platform.design_system_font WHERE tenant_id = :tenant AND deleted_at IS NULL")
                    .param("tenant", tenantId).query((rs, i) -> new long[]{rs.getLong("files"), rs.getLong("total")})
                    .single();
            if (held[0] + 1 > MAX_FILES || held[1] + bytes.length > MAX_TOTAL) {
                throw DesignSystemError.FONT_QUOTA.refuse();
            }
            String actor = context.userId().toString();
            UUID id;
            if (existing.isPresent()) {
                id = existing.get().id();
                jdbc.sql("UPDATE platform.design_system_font SET deleted_at = NULL WHERE tenant_id = :tenant AND id = :id")
                        .param("tenant", tenantId).param("id", id).update();
            } else {
                id = jdbc.sql("INSERT INTO platform.design_system_font (tenant_id, sha256, size_bytes, data, created_by) "
                                + "VALUES (:tenant, :sha, :size, :data, :actor) RETURNING id")
                        .param("tenant", tenantId).param("sha", sha).param("size", bytes.length)
                        .param("data", bytes).param("actor", actor).query(UUID.class).single();
            }
            audit.record(tenantId, context.userId(), "design_font.uploaded", "design_font", id, null);
            return new Font(sha, bytes.length, existing.map(Existing::published).orElse(false));
        });
    }

    /** The staff view of a draft or published file: not for public caching. */
    byte[] read(Jwt token, UUID tenantId, String sha256) {
        return gate.read(token, tenantId, context -> jdbc.sql("SELECT data FROM platform.design_system_font "
                        + "WHERE tenant_id = :tenant AND sha256 = :sha AND deleted_at IS NULL")
                .param("tenant", tenantId).param("sha", sha256).query((rs, i) -> rs.getBytes("data")).optional()
                .orElseThrow(DesignSystemError.FONT_NOT_FOUND::refuse));
    }

    /** Removes an unpublished file. */
    void remove(Jwt token, UUID tenantId, String sha256) {
        gate.change(token, tenantId, context -> {
            record Row(UUID id, boolean published) {
            }
            Row row = jdbc.sql("SELECT id, published_at IS NOT NULL AS published FROM platform.design_system_font "
                            + "WHERE tenant_id = :tenant AND sha256 = :sha AND deleted_at IS NULL")
                    .param("tenant", tenantId).param("sha", sha256)
                    .query((rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getBoolean("published"))).optional()
                    .orElseThrow(DesignSystemError.FONT_NOT_FOUND::refuse);
            if (row.published()) {
                throw DesignSystemError.FONT_PUBLISHED.refuse();
            }
            jdbc.sql("UPDATE platform.design_system_font SET deleted_at = now() WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", tenantId).param("id", row.id()).update();
            audit.record(tenantId, context.userId(), "design_font.removed", "design_font", row.id(), null);
            return null;
        });
    }

    /** Makes the named files public, inside the publishing transaction; every one must exist. */
    void publish(UUID tenantId, List<String> hashes) {
        if (hashes.isEmpty()) {
            return;
        }
        int found = jdbc.sql("SELECT count(*) FROM platform.design_system_font WHERE tenant_id = :tenant "
                        + "AND deleted_at IS NULL AND sha256 IN (:hashes)")
                .param("tenant", tenantId).param("hashes", hashes).query(Integer.class).single();
        if (found != hashes.size()) {
            throw DesignSystemError.FONT_MISSING.refuse();
        }
        jdbc.sql("UPDATE platform.design_system_font SET published_at = now() WHERE tenant_id = :tenant "
                        + "AND deleted_at IS NULL AND published_at IS NULL AND sha256 IN (:hashes)")
                .param("tenant", tenantId).param("hashes", hashes).update();
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
