package com.brewflock.platformservice.tenancy.internal.web;

import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.tenancy.internal.OwnTenants;
import com.brewflock.platformservice.tenancy.internal.TenantMembers;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MyTenantsController {

    private final OwnTenants tenants;
    private final IdentityFacade identity;

    MyTenantsController(OwnTenants tenants, IdentityFacade identity) {
        this.tenants = tenants;
        this.identity = identity;
    }

    @Operation(summary = "The tenants the signed-in user belongs to")
    @SecurityRequirement(name = "bearer")
    @GetMapping("/api/v1/me/tenants")
    TenantMembers.Page<OwnTenants.Item> mine(@AuthenticationPrincipal Jwt token,
                                             @RequestParam(defaultValue = "0") @Min(0) int page,
                                             @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return tenants.of(identity.resolve(token).userId(), page, size);
    }
}
