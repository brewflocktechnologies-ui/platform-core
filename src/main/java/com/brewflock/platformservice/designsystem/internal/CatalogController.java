package com.brewflock.platformservice.designsystem.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The all-tenants catalogue for platform administrators; the security chain requires the platform-admin role. */
@RestController
@SecurityRequirement(name = "bearer")
class CatalogController {

    private final CatalogService catalog;

    CatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @Operation(summary = "The published design systems of every tenant (platform-admin); replaces the Studio's "
            + "token-protected catalogue")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "403", description = "Not a platform administrator")
    @GetMapping("/api/v1/design-systems/catalog")
    CatalogService.Catalog catalog() {
        return catalog.catalog();
    }
}
