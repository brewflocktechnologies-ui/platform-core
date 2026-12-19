package com.brewflock.platformservice.designsystem.internal;

import com.brewflock.platformservice.tenancy.TenantWork;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What the public may read: the published files of a design system and the published fonts of a tenant. A request
 * has no tenant, so the slug is looked up in {@code design_system_directory} (ids only, published rows only, readable
 * while no tenant is set); the content is then read inside that tenant's transaction, so row-level security stays on.
 * Anything malformed, unknown, unpublished, removed or of an inactive tenant is simply not found.
 */
@Service
class PublicDesignService {

    private static final Pattern SYSTEM = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*(--[a-z0-9]+(-[a-z0-9]+)*)?");
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z][0-9A-Za-z.+-]{0,63}");
    private static final Pattern TENANT_KEY = Pattern.compile("[a-z][a-z0-9-]{2,62}");
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");

    /** The three files of a version, and the column each is read from (never built from the request). */
    enum Artifact {
        TOKENS_CSS("tokens.css", "tokens_css", "text/css; charset=utf-8"),
        TOKENS_JSON("tokens.json", "tokens_json", "application/json; charset=utf-8"),
        MANIFEST_JSON("manifest.json", "manifest_json", "application/json; charset=utf-8");

        final String file;
        final String column;
        final String contentType;

        Artifact(String file, String column, String contentType) {
            this.file = file;
            this.column = column;
            this.contentType = contentType;
        }

        static Optional<Artifact> of(String file) {
            for (Artifact artifact : values()) {
                if (artifact.file.equals(file)) {
                    return Optional.of(artifact);
                }
            }
            return Optional.empty();
        }
    }

    private static final Pattern ORIGIN = Pattern.compile("https?://[A-Za-z0-9.-]{1,253}(:[0-9]{1,5})?");

    /** The attributes a page's widget takes from the Studio; {@code attributes} null: never saved, the snippet applies. */
    record EmbedConfig(Map<String, String> attributes) {
    }

    private final TenantWork work;
    private final JdbcClient jdbc;
    private final DesignWidgetService widgets;

    PublicDesignService(TenantWork work, JdbcClient jdbc, DesignWidgetService widgets) {
        this.work = work;
        this.jdbc = jdbc;
        this.widgets = widgets;
    }

    /** Empty: no such published system. Three answers otherwise, as the Studio gave them (see {@link EmbedConfig}). */
    Optional<EmbedConfig> embedConfig(String systemId) {
        return tenantOfSystem(systemId).flatMap(tenant -> work.run(tenant, () -> {
            if (!work.active()) {
                return Optional.empty();
            }
            return jdbc.sql(DesignWidgetService.EFFECTIVE_SQL).param("tenant", tenant).param("id", systemId)
                    .query((rs, i) -> Optional.ofNullable(widgets.effective(rs.getString("own"),
                            rs.getString("dflt"), rs.getBoolean("is_default"))))
                    .optional().map(found -> {
                        Map<String, String> attributes = found.orElse(null);
                        if (attributes != null) {
                            return new EmbedConfig(attributes);
                        }
                        boolean saved = jdbc.sql(DesignWidgetService.SAVED_SQL).param("tenant", tenant)
                                .query(Boolean.class).optional().orElse(false);
                        return new EmbedConfig(saved ? Map.<String, String>of() : null);
                    });
        }));
    }

    /** The origins that may frame the chat panel: those of the tenant's enabled widget sites; none when unknown. */
    List<String> frameAncestors(String systemId) {
        if (systemId == null) {
            return List.of();
        }
        return tenantOfSystem(systemId).map(tenant -> work.run(tenant, () -> work.active()
                ? jdbc.sql("SELECT DISTINCT o FROM platform.chat_widget_site s, unnest(s.allowed_origins) AS o "
                                + "WHERE s.tenant_id = :tenant AND s.enabled ORDER BY o LIMIT 100")
                        .param("tenant", tenant).query(String.class).list().stream()
                        // Nothing else may reach a CSP: one stray space or semicolon would add a directive
                        .filter(origin -> ORIGIN.matcher(origin).matches()).toList()
                : List.<String>of())).orElse(List.of());
    }

    Optional<String> current(String systemId) {
        return tenantOfSystem(systemId).flatMap(tenant -> work.run(tenant, () -> work.active()
                ? jdbc.sql("SELECT current_version FROM platform.design_system WHERE tenant_id = :tenant "
                                + "AND system_id = :id AND deleted_at IS NULL AND current_version IS NOT NULL")
                        .param("tenant", tenant).param("id", systemId).query(String.class).optional()
                : Optional.empty()));
    }

    Optional<String> artifact(String systemId, String version, Artifact artifact) {
        if (!VERSION.matcher(version).matches()) {
            return Optional.empty();
        }
        return tenantOfSystem(systemId).flatMap(tenant -> work.run(tenant, () -> work.active()
                ? jdbc.sql("SELECT v." + artifact.column + " FROM platform.design_system_version v "
                                + "JOIN platform.design_system s ON s.tenant_id = v.tenant_id "
                                + "AND s.id = v.design_system_id WHERE s.tenant_id = :tenant AND s.system_id = :id "
                                + "AND s.deleted_at IS NULL AND v.version = :version")
                        .param("tenant", tenant).param("id", systemId).param("version", version)
                        .query(String.class).optional()
                : Optional.empty()));
    }

    Optional<byte[]> font(String tenantKey, String sha256) {
        if (!TENANT_KEY.matcher(tenantKey).matches() || !SHA.matcher(sha256).matches()) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT tenant_id FROM platform.design_system_directory WHERE tenant_key = :key AND published "
                        + "LIMIT 1")
                .param("key", tenantKey).query(UUID.class).optional()
                .flatMap(tenant -> work.run(tenant, () -> work.active()
                        ? jdbc.sql("SELECT data FROM platform.design_system_font WHERE tenant_id = :tenant "
                                        + "AND sha256 = :sha AND published_at IS NOT NULL AND deleted_at IS NULL")
                                .param("tenant", tenant).param("sha", sha256)
                                .query((rs, i) -> rs.getBytes("data")).optional()
                        : Optional.empty()));
    }

    // No tenant is set here: the directory's public policy shows published rows only
    private Optional<UUID> tenantOfSystem(String systemId) {
        if (systemId.length() > 64 || !SYSTEM.matcher(systemId).matches()) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT tenant_id FROM platform.design_system_directory WHERE system_id = :id AND published")
                .param("id", systemId).query(UUID.class).optional();
    }
}
