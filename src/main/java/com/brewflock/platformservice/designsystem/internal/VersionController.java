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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Published versions of a design system, for the members of the tenant (same gate as the systems). */
@RestController
@SecurityRequirement(name = "bearer")
class VersionController {

    private static final String BASE = "/api/v1/design-systems/{systemId}";
    private static final String VERSION = "[0-9A-Za-z][0-9A-Za-z.+-]{0,63}";

    record VersionList(List<VersionService.Summary> versions) {
    }

    record PublishBody(@NotNull @Pattern(regexp = VERSION) String version,
                       @NotNull @Pattern(regexp = VERSION) String canonicalVersion,
                       @NotNull @Pattern(regexp = "PUBLISH|RECOMPILE") String reason,
                       @NotNull @Size(min = 1, max = 80) String label,
                       @Size(max = 64) String extendsSystem,
                       @NotNull Map<String, Object> input,
                       @NotNull String tokensCss, @NotNull String tokensJson, @NotNull String manifestJson,
                       @Size(max = 10) List<@Pattern(regexp = "[0-9a-f]{64}") String> fonts) {
    }

    record CurrentBody(@NotNull @Pattern(regexp = VERSION) String version) {
    }

    private final VersionService versions;

    VersionController(VersionService versions) {
        this.versions = versions;
    }

    @Operation(summary = "The published versions, newest first")
    @GetMapping(BASE + "/versions")
    VersionList list(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                     @PathVariable String systemId) {
        return new VersionList(versions.list(token, tenantId, systemId));
    }

    @Operation(summary = "One version with its input and artifacts, byte for byte")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "404", description = "No such design system or version")
    @GetMapping(BASE + "/versions/{version}")
    VersionService.Full get(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                            @PathVariable String systemId, @PathVariable String version) {
        return versions.get(token, tenantId, systemId, version);
    }

    @Operation(summary = "Publish a version and make it current (design.manage); repeating a key returns the first answer")
    @ApiResponse(responseCode = "201", description = "Published")
    @ApiResponse(responseCode = "409", description = "That version is already published")
    @ApiResponse(responseCode = "413", description = "An artifact is larger than 1 MiB or the input larger than 256 KiB")
    @ApiResponse(responseCode = "422", description = "tokensJson or manifestJson is not JSON")
    @PostMapping(BASE + "/versions")
    @ResponseStatus(HttpStatus.CREATED)
    VersionService.Full publish(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                                @PathVariable String systemId,
                                @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                @Valid @RequestBody PublishBody request) {
        return versions.publish(token, tenantId, systemId, new VersionService.Publish(request.version(),
                request.canonicalVersion(), request.reason(), request.label(), request.extendsSystem(),
                request.input(), request.tokensCss(), request.tokensJson(), request.manifestJson(),
                request.fonts() == null ? List.of() : request.fonts().stream().distinct().toList()), idempotencyKey);
    }

    @Operation(summary = "Make a published version current: rollback or roll forward (design.manage)")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(responseCode = "409", description = "That version is not published")
    @PutMapping(BASE + "/current")
    VersionService.Full setCurrent(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                                   @PathVariable String systemId, @Valid @RequestBody CurrentBody request) {
        return versions.setCurrent(token, tenantId, systemId, request.version());
    }
}
