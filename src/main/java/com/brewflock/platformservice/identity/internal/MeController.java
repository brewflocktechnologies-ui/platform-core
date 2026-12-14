package com.brewflock.platformservice.identity.internal;

import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.identity.IdentityPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class MeController {

    private final IdentityFacade identity;

    MeController(IdentityFacade identity) {
        this.identity = identity;
    }

    @Operation(summary = "The signed-in platform user",
            description = "Created on the first call. No tenant or membership is implied.")
    @SecurityRequirement(name = "bearer")
    @ApiResponse(responseCode = "200", description = "The platform identity")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token")
    @ApiResponse(responseCode = "403", description = "The account is not active")
    @GetMapping("/me")
    IdentityPrincipal me(@AuthenticationPrincipal Jwt token) {
        return identity.resolve(token);
    }
}
