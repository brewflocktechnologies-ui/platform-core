package com.brewflock.platformservice.designsystem.internal;

import com.brewflock.platformservice.tenancy.TenantAudit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The chat widget's look for one design system, as the {@code data-*} attributes the loader reads (the Studio turns its
 * form into them; this module keeps them as given and checks only their structure, as chat's widget config does).
 * A variant keeps its own attributes once saved and follows the default system's until then. The tenant's
 * {@code widget_saved} flag tells the public config apart "never saved here" (the page's snippet applies) from "saved,
 * even to the defaults".
 */
@Service
class DesignWidgetService {

    /** The row of a system and its tenant's default system, as text (jsonb is parsed here, not by the driver). */
    static final String EFFECTIVE_SQL = "SELECT s.is_default, s.widget::text AS own, d.widget::text AS dflt "
            + "FROM platform.design_system s LEFT JOIN platform.design_system d ON d.tenant_id = s.tenant_id "
            + "AND d.is_default AND d.deleted_at IS NULL WHERE s.tenant_id = :tenant AND s.system_id = :id "
            + "AND s.deleted_at IS NULL";

    static final String SAVED_SQL = "SELECT widget_saved FROM platform.design_tenant_setting WHERE tenant_id = :tenant";

    private static final Pattern NAME = Pattern.compile("data-[a-z0-9-]{1,60}");
    // These say where the widget is and who it is for: the page's snippet decides them
    private static final Set<String> SNIPPET_ONLY = Set.of("data-widget-key", "data-api", "data-system", "data-mode",
            "data-dir");
    private static final TypeReference<LinkedHashMap<String, String>> ATTRIBUTES = new TypeReference<>() {
    };

    /** {@code own}: the system's own attributes (a variant that was never saved has none and follows the default). */
    record Widget(boolean saved, boolean own, Map<String, String> attributes) {
    }

    private record Row(boolean isDefault, String own, String dflt) {
    }

    private final DesignSystemService systems;
    private final TenantAudit audit;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    DesignWidgetService(DesignSystemService systems, TenantAudit audit, JdbcClient jdbc, JsonMapper json) {
        this.systems = systems;
        this.audit = audit;
        this.jdbc = jdbc;
        this.json = json;
    }

    Widget read(Jwt token, UUID tenantId, String systemId) {
        return systems.read(token, tenantId, context -> current(tenantId, systemId));
    }

    Widget save(Jwt token, UUID tenantId, String systemId, Map<String, String> attributes) {
        Map<String, String> checked = checked(attributes);
        return systems.change(token, tenantId, context -> {
            Row row = row(tenantId, systemId);
            // The default's settings equal to the defaults are stored as none; a variant's always, so they stop
            // following the default's
            String text = row.isDefault() && checked.isEmpty() ? null : json.writeValueAsString(checked);
            store(tenantId, systemId, text, context.userId());
            audit.record(tenantId, context.userId(), "design_system.widget_saved", "design_system",
                    id(tenantId, systemId), null);
            return current(tenantId, systemId);
        });
    }

    /** The default system back to the built-in defaults, or a variant back to following the default's settings. */
    void reset(Jwt token, UUID tenantId, String systemId) {
        systems.change(token, tenantId, context -> {
            row(tenantId, systemId);
            store(tenantId, systemId, null, context.userId());
            audit.record(tenantId, context.userId(), "design_system.widget_reset", "design_system",
                    id(tenantId, systemId), null);
            return null;
        });
    }

    /** The system's effective attributes: its own, else the default system's for a variant, else none. */
    Map<String, String> effective(String own, String dflt, boolean isDefault) {
        String text = own != null ? own : (isDefault ? null : dflt);
        return text == null ? null : parse(text);
    }

    Map<String, String> parse(String text) {
        return json.readValue(text, ATTRIBUTES);
    }

    private Widget current(UUID tenantId, String systemId) {
        Row row = row(tenantId, systemId);
        boolean saved = jdbc.sql(SAVED_SQL).param("tenant", tenantId).query(Boolean.class).optional().orElse(false);
        Map<String, String> attributes = effective(row.own(), row.dflt(), row.isDefault());
        return new Widget(saved, row.isDefault() || row.own() != null,
                attributes == null ? Map.of() : attributes);
    }

    private Row row(UUID tenantId, String systemId) {
        return jdbc.sql(EFFECTIVE_SQL).param("tenant", tenantId).param("id", systemId)
                .query((rs, i) -> new Row(rs.getBoolean("is_default"), rs.getString("own"), rs.getString("dflt")))
                .optional().orElseThrow(DesignSystemError.NOT_FOUND::refuse);
    }

    private UUID id(UUID tenantId, String systemId) {
        return jdbc.sql("SELECT id FROM platform.design_system WHERE tenant_id = :tenant AND system_id = :id")
                .param("tenant", tenantId).param("id", systemId).query(UUID.class).single();
    }

    private void store(UUID tenantId, String systemId, String text, UUID actor) {
        jdbc.sql("UPDATE platform.design_system SET widget = CAST(:widget AS jsonb), updated_at = now(), "
                        + "updated_by = :actor WHERE tenant_id = :tenant AND system_id = :id AND deleted_at IS NULL")
                .param("widget", text).param("actor", actor.toString()).param("tenant", tenantId)
                .param("id", systemId).update();
        jdbc.sql("INSERT INTO platform.design_tenant_setting (tenant_id, widget_saved, created_by, updated_by) "
                        + "VALUES (:tenant, true, :actor, :actor) ON CONFLICT (tenant_id) DO UPDATE "
                        + "SET widget_saved = true, updated_at = now(), updated_by = :actor")
                .param("tenant", tenantId).param("actor", actor.toString()).update();
    }

    /** The attributes, or 422. Structure only: the widget checks every value itself and drops what it does not know. */
    private Map<String, String> checked(Map<String, String> attributes) {
        if (attributes == null || attributes.size() > 150) {
            throw DesignSystemError.WIDGET_INVALID.refuse();
        }
        var checked = new LinkedHashMap<String, String>();
        for (var entry : attributes.entrySet()) {
            String name = entry.getKey();
            String value = entry.getValue();
            // jsonb holds neither U+0000 nor half a surrogate pair
            if (name == null || !NAME.matcher(name).matches() || SNIPPET_ONLY.contains(name) || value == null
                    || value.length() > 2048 || value.indexOf(0) >= 0
                    || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
                throw DesignSystemError.WIDGET_INVALID.refuse();
            }
            checked.put(name, value);
        }
        if (json.writeValueAsString(checked).getBytes(StandardCharsets.UTF_8).length > 16_384) {
            throw DesignSystemError.WIDGET_INVALID.refuse();
        }
        return checked;
    }
}
