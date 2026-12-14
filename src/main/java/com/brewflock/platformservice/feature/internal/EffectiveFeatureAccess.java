package com.brewflock.platformservice.feature.internal;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.entitlement.Capability;
import com.brewflock.platformservice.entitlement.EntitlementService;
import com.brewflock.platformservice.entitlement.Entitlements;
import com.brewflock.platformservice.feature.CapabilityAccess;
import com.brewflock.platformservice.feature.FeatureAccessService;
import com.brewflock.platformservice.feature.TenantCapabilities;
import com.brewflock.platformservice.tenancy.TenantAccess;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.UUID;

@Service
class EffectiveFeatureAccess implements FeatureAccessService, TenantCapabilities {

    private final TenantAccess tenants;
    private final EntitlementService entitlements;
    private final RolloutFlags flags;
    private final MeterRegistry meters;

    EffectiveFeatureAccess(TenantAccess tenants, EntitlementService entitlements, RolloutFlags flags,
                           MeterRegistry meters) {
        this.tenants = tenants;
        this.entitlements = entitlements;
        this.flags = flags;
        this.meters = meters;
    }

    @Override
    public TenantFeatures of(Jwt token, UUID tenantId) {
        Entitlements bought = bought(token, tenantId);
        return new TenantFeatures(bought.plan(), bought.status(), Arrays.stream(Capability.values())
                .map(capability -> access(tenantId, bought, capability)).toList());
    }

    @Override
    public CapabilityAccess of(Jwt token, UUID tenantId, String capabilityCode) {
        Entitlements bought = bought(token, tenantId);
        return Capability.of(capabilityCode).map(capability -> access(tenantId, bought, capability))
                .orElseGet(() -> new CapabilityAccess(capabilityCode, false, false, false));
    }

    @Override
    public boolean allows(UUID tenantId, Capability capability) {
        return access(tenantId, entitlements.of(tenantId), capability).allowed();
    }

    // Membership and an active tenant are verified before anything is evaluated for it
    Entitlements bought(Jwt token, UUID tenantId) {
        return tenants.read(token, tenantId, Permissions.TENANT_READ, context -> entitlements.of(tenantId));
    }

    private CapabilityAccess access(UUID tenantId, Entitlements bought, Capability capability) {
        boolean entitled = bought.includes(capability);
        boolean rolledOut = flags.rolledOut(capability, tenantId, bought.plan());
        boolean allowed = entitled && rolledOut;
        meters.counter("feature.evaluations", "capability", capability.name(), "allowed", Boolean.toString(allowed))
                .increment();
        return new CapabilityAccess(capability.name(), entitled, rolledOut, allowed);
    }
}
