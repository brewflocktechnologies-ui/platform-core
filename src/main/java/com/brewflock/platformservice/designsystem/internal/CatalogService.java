package com.brewflock.platformservice.designsystem.internal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.brewflock.platformservice.tenancy.TenantWork;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The published design systems of every tenant, for platform administrators (the lab and Storybook dev servers). The
 * tenants come from {@code design_system_directory} (published rows, readable with no tenant set); each tenant's
 * systems are then read in that tenant's own transaction, so row-level security stays on. The caller's role is checked
 * by the security chain, not here. Built-in presets and fixtures are not in the database: the Studio keeps them.
 */
@Service
class CatalogService {

    private static final String PUBLIC = "/api/v1/public/ds/";

    record Owner(UUID id, String name, String key) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Entry(String id, String label, String version, @JsonProperty("extends") String extendsSystem,
                 String canonicalVersion, String kind, Owner tenant, @JsonProperty("default") boolean isDefault,
                 Map<String, String> assets) {
    }

    record Catalog(Instant generatedAt, List<Entry> systems) {
    }

    private final TenantWork work;
    private final JdbcClient jdbc;

    CatalogService(TenantWork work, JdbcClient jdbc) {
        this.work = work;
        this.jdbc = jdbc;
    }

    Catalog catalog() {
        List<UUID> tenants = jdbc.sql("SELECT DISTINCT tenant_id FROM platform.design_system_directory "
                + "WHERE published").query(UUID.class).list();
        var entries = new ArrayList<Entry>();
        for (UUID tenant : tenants) {
            entries.addAll(work.run(tenant, () -> work.active() ? of(tenant) : List.<Entry>of()));
        }
        entries.sort(Comparator.comparing((Entry e) -> e.tenant().key()).thenComparing(e -> !e.isDefault())
                .thenComparing(Entry::id));
        return new Catalog(Instant.now(), entries);
    }

    private List<Entry> of(UUID tenant) {
        Owner owner = jdbc.sql("SELECT id, name, tenant_key FROM platform.tenant WHERE id = :tenant")
                .param("tenant", tenant)
                .query((rs, i) -> new Owner(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("tenant_key"))).single();
        return jdbc.sql("SELECT s.system_id, s.is_default, v.version, v.label, v.extends_system, v.canonical_version "
                        + "FROM platform.design_system s JOIN platform.design_system_version v "
                        + "ON v.tenant_id = s.tenant_id AND v.design_system_id = s.id AND v.version = s.current_version "
                        + "WHERE s.tenant_id = :tenant AND s.deleted_at IS NULL ORDER BY s.system_id")
                .param("tenant", tenant).query((rs, i) -> {
                    String id = rs.getString("system_id");
                    String version = rs.getString("version");
                    var assets = new LinkedHashMap<String, String>();
                    for (String file : List.of("tokens.css", "tokens.json", "manifest.json")) {
                        assets.put(file, PUBLIC + id + "/" + version + "/" + file);
                    }
                    return new Entry(id, rs.getString("label"), version, rs.getString("extends_system"),
                            rs.getString("canonical_version"), "tenant", owner, rs.getBoolean("is_default"), assets);
                }).list();
    }
}
