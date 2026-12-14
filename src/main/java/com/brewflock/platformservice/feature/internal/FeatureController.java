package com.brewflock.platformservice.feature.internal;

import com.brewflock.platformservice.entitlement.Entitlements;
import com.brewflock.platformservice.feature.CapabilityAccess;
import com.brewflock.platformservice.feature.FeatureAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * For members of the tenant. The id in the path or header only selects: every call verifies an active
 * membership before answering.
 */
@RestController
@SecurityRequirement(name = "bearer")
class FeatureController {

    private static final String TENANT = "/api/v1/tenants/{tenantId}";

    record EntitlementsResponse(String plan, String subscriptionStatus, boolean current, List<String> capabilities) {
    }

    record SupportSettingsRequest(@NotNull SupportMode mode) {
    }

    private final EffectiveFeatureAccess features;
    private final SupportSettings support;

    FeatureController(EffectiveFeatureAccess features, SupportSettings support) {
        this.features = features;
        this.support = support;
    }

    @Operation(summary = "What the selected tenant can use now")
    @GetMapping("/api/v1/me/capabilities")
    FeatureAccessService.TenantFeatures mine(@AuthenticationPrincipal Jwt token,
                                             @RequestHeader("X-Tenant-ID") UUID tenantId) {
        return features.of(token, tenantId);
    }

    @Operation(summary = "What the tenant has bought, whatever is rolled out")
    @GetMapping(TENANT + "/entitlements")
    EntitlementsResponse entitlements(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId) {
        Entitlements bought = features.bought(token, tenantId);
        return new EntitlementsResponse(bought.plan(), bought.status(), bought.current(),
                bought.capabilities().stream().map(Enum::name).sorted().toList());
    }

    @Operation(summary = "One capability; an unknown code is not allowed")
    @GetMapping(TENANT + "/capabilities/{capabilityCode}")
    CapabilityAccess capability(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId,
                                @PathVariable String capabilityCode) {
        return features.of(token, tenantId, capabilityCode);
    }

    @Operation(summary = "The tenant's support mode")
    @GetMapping(TENANT + "/support-settings")
    SupportSettings.Setting supportSettings(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId) {
        return support.get(token, tenantId);
    }

    @Operation(summary = "Set the support mode (support.manage); the plan must include what it needs")
    @PatchMapping(TENANT + "/support-settings")
    SupportSettings.Setting setSupportSettings(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId,
                                               @Valid @RequestBody SupportSettingsRequest request) {
        return support.set(token, tenantId, request.mode());
    }
}
