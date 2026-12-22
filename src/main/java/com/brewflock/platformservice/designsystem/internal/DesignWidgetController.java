package com.brewflock.platformservice.designsystem.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/** The chat widget's look for one design system, for the tenant's members (the Studio's Customisation page). */
@RestController
@SecurityRequirement(name = "bearer")
class DesignWidgetController {

    private static final String PATH = "/api/v1/design-systems/{systemId}/widget";

    record NewWidget(@NotNull Map<String, String> attributes) {
    }

    private final DesignWidgetService widgets;

    DesignWidgetController(DesignWidgetService widgets) {
        this.widgets = widgets;
    }

    @Operation(summary = "The widget settings of a design system: its own, or the default system's for a variant "
            + "that has none (own is false)")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No such design system")
    @GetMapping(PATH)
    DesignWidgetService.Widget read(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                              @PathVariable String systemId) {
        return widgets.read(token, tenantId, systemId);
    }

    @Operation(summary = "Save the widget settings (design.manage) as data-* attributes; structure is checked, "
            + "the widget checks the values")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No such design system")
    @ApiResponse(responseCode = "422", description = "Not valid attributes")
    @PutMapping(PATH)
    DesignWidgetService.Widget save(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                              @PathVariable String systemId, @Valid @RequestBody NewWidget request) {
        return widgets.save(token, tenantId, systemId, request.attributes());
    }

    @Operation(summary = "Reset the widget settings (design.manage): the default system returns to the built-in "
            + "defaults, a variant to following the default system")
    @ApiResponse(responseCode = "204", description = "Reset")
    @ApiResponse(responseCode = "404", description = "No such design system")
    @DeleteMapping(PATH)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
               @PathVariable String systemId) {
        widgets.reset(token, tenantId, systemId);
    }
}
