package com.brewflock.platformservice.entitlement.internal;

import com.brewflock.platformservice.entitlement.Entitlements;
import com.brewflock.platformservice.identity.IdentityFacade;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Platform administrators only: SecurityConfig. */
@RestController
@SecurityRequirement(name = "bearer")
class SubscriptionController {

    private static final String PATH = "/api/v1/tenants/{tenantId}/subscription";

    record SubscriptionRequest(@NotNull SubscriptionService.Plan plan, @NotNull SubscriptionService.Status status) {
    }

    record SubscriptionResponse(String plan, String status, boolean current, List<String> capabilities) {
        static SubscriptionResponse of(Entitlements e) {
            return new SubscriptionResponse(e.plan(), e.status(), e.current(),
                    e.capabilities().stream().map(Enum::name).sorted().toList());
        }
    }

    private final SubscriptionService subscriptions;
    private final IdentityFacade identity;

    SubscriptionController(SubscriptionService subscriptions, IdentityFacade identity) {
        this.subscriptions = subscriptions;
        this.identity = identity;
    }

    @Operation(summary = "A tenant's plan")
    @GetMapping(PATH)
    SubscriptionResponse get(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId) {
        identity.resolve(token);
        return SubscriptionResponse.of(subscriptions.get(tenantId));
    }

    @Operation(summary = "Set a tenant's plan and subscription status")
    @PutMapping(PATH)
    SubscriptionResponse set(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId,
                             @Valid @RequestBody SubscriptionRequest request) {
        return SubscriptionResponse.of(subscriptions.set(
                identity.resolve(token).userId(), tenantId, request.plan(), request.status()));
    }
}
