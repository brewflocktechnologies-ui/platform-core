package com.brewflock.platformservice.feature.internal;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.entitlement.Capability;
import com.brewflock.platformservice.entitlement.EntitlementService;
import com.brewflock.platformservice.entitlement.Entitlements;
import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.TenantAccess;
import com.brewflock.platformservice.tenancy.TenantAudit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** The tenant's default support mode, kept in platform.tenant_settings. */
@Service
class SupportSettings {

    /** @param missing what the plan no longer includes for this mode, for example after a downgrade */
    record Setting(SupportMode mode, boolean usable, List<String> missing) {
    }

    private final TenantAccess tenants;
    private final EntitlementService entitlements;
    private final TenantAudit audit;
    private final JdbcClient jdbc;

    SupportSettings(TenantAccess tenants, EntitlementService entitlements, TenantAudit audit, JdbcClient jdbc) {
        this.tenants = tenants;
        this.entitlements = entitlements;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    Setting get(Jwt token, UUID tenantId) {
        return tenants.read(token, tenantId, Permissions.TENANT_READ,
                context -> setting(current(tenantId), entitlements.of(tenantId)));
    }

    Setting set(Jwt token, UUID tenantId, SupportMode mode) {
        return tenants.change(token, tenantId, Permissions.SUPPORT_MANAGE, context -> {
            Entitlements bought = entitlements.of(tenantId);
            Setting wanted = setting(mode, bought);
            if (!wanted.usable()) {
                throw new DomainException(DomainException.Kind.UNPROCESSABLE,
                        "The plan does not include " + String.join(", ", wanted.missing()));
            }
            if (current(tenantId) == mode) {
                return wanted;
            }
            UUID id = jdbc.sql("INSERT INTO platform.tenant_settings (tenant_id, settings, created_by, updated_by) "
                            + "VALUES (:tenant, jsonb_build_object('supportMode', CAST(:mode AS text)), :actor, :actor) "
                            + "ON CONFLICT (tenant_id) DO UPDATE SET settings = platform.tenant_settings.settings "
                            + "|| excluded.settings, updated_at = now(), updated_by = excluded.updated_by RETURNING id")
                    .param("tenant", tenantId).param("mode", mode.name()).param("actor", context.userId().toString())
                    .query(UUID.class).single();
            audit.recordValue(tenantId, context.userId(), "support_settings.changed", "tenant_settings", id,
                    mode.name());
            return wanted;
        });
    }

    private SupportMode current(UUID tenantId) {
        return jdbc.sql("SELECT settings ->> 'supportMode' FROM platform.tenant_settings WHERE tenant_id = :tenant")
                .param("tenant", tenantId).query(String.class).optional()
                .map(SupportMode::valueOf).orElse(SupportMode.HUMAN_ONLY);
    }

    private static Setting setting(SupportMode mode, Entitlements bought) {
        List<String> missing = mode.required().stream().filter(c -> !bought.includes(c))
                .map(Capability::name).collect(Collectors.toList());
        return new Setting(mode, missing.isEmpty(), missing);
    }
}
