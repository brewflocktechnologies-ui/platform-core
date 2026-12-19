package com.brewflock.platformservice.designsystem.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A tenant's design systems, for its members: the tenant comes from {@code X-Tenant-ID} and every call verifies an
 * active membership, the permission and the design-studio capability.
 */
@RestController
@SecurityRequirement(name = "bearer")
class DesignSystemController {

    private static final String BASE = "/api/v1/design-systems";

    record SystemList(List<DesignSystemService.Design> systems) {
    }

    record NewSystem(@NotNull @Pattern(regexp = "[a-z0-9]+(-[a-z0-9]+)*(--[a-z0-9]+(-[a-z0-9]+)*)?")
                     @Size(max = 64) String systemId,
                     @Size(max = 80) String label) {
    }

    record Rename(@NotNull @Size(min = 1, max = 80) String label) {
    }

    record DraftBody(@NotNull Map<String, Object> input) {
    }

    private final DesignSystemService systems;

    DesignSystemController(DesignSystemService systems) {
        this.systems = systems;
    }

    @Operation(summary = "The tenant's design systems, the default first")
    @GetMapping(BASE)
    SystemList list(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId) {
        return new SystemList(systems.list(token, tenantId));
    }

    @Operation(summary = "Create a design system (design.manage); an id removed earlier is restored")
    @ApiResponse(responseCode = "201", description = "Created or restored")
    @ApiResponse(responseCode = "409", description = "It already exists")
    @ApiResponse(responseCode = "422", description = "The id does not start with the tenant key")
    @PostMapping(BASE)
    @ResponseStatus(HttpStatus.CREATED)
    DesignSystemService.Design create(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                                      @Valid @RequestBody NewSystem request) {
        return systems.create(token, tenantId, request.systemId(), request.label());
    }

    @Operation(summary = "Rename a design system (design.manage)")
    @PatchMapping(BASE + "/{systemId}")
    DesignSystemService.Design rename(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                                      @PathVariable String systemId, @Valid @RequestBody Rename request) {
        return systems.rename(token, tenantId, systemId, request.label());
    }

    @Operation(summary = "Remove a design system (design.manage); soft: its slug and versions are kept")
    @ApiResponse(responseCode = "204", description = "Removed")
    @DeleteMapping(BASE + "/{systemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                @PathVariable String systemId, @RequestParam(required = false) String confirm) {
        systems.remove(token, tenantId, systemId, confirm);
    }

    @Operation(summary = "The draft input of a design system; null before the first save")
    @GetMapping(BASE + "/{systemId}/draft")
    DesignSystemService.Draft draft(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                                    @PathVariable String systemId) {
        return systems.draft(token, tenantId, systemId);
    }

    @Operation(summary = "Replace the draft input (design.manage), at most 256 KiB")
    @PutMapping(BASE + "/{systemId}/draft")
    DesignSystemService.Draft saveDraft(@AuthenticationPrincipal Jwt token,
                                        @RequestHeader("X-Tenant-ID") UUID tenantId, @PathVariable String systemId,
                                        @Valid @RequestBody DraftBody request) {
        return systems.saveDraft(token, tenantId, systemId, request.input());
    }
}
