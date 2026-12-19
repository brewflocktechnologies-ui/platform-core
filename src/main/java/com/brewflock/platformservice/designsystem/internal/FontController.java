package com.brewflock.platformservice.designsystem.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * A tenant's font files, for its members. The path is {@code /design-fonts}, not under {@code /design-systems},
 * so no system id can ever be mistaken for it. The public file route is separate and has no session.
 */
@RestController
@SecurityRequirement(name = "bearer")
class FontController {

    private static final String BASE = "/api/v1/design-fonts";
    private static final String SHA = "{sha256:[0-9a-f]{64}}";
    private static final String WOFF2 = "font/woff2";

    private final FontService fonts;

    FontController(FontService fonts) {
        this.fonts = fonts;
    }

    @Operation(summary = "Upload a WOFF2 file as a draft (design.manage); the body is the file, at most 2 MiB")
    @ApiResponse(responseCode = "201", description = "Stored, or already there")
    @ApiResponse(responseCode = "409", description = "The tenant's quota (10 files, 10 MiB) is used")
    @ApiResponse(responseCode = "413", description = "The file is larger than 2 MiB")
    @ApiResponse(responseCode = "422", description = "The file is not WOFF2")
    @PostMapping(value = BASE, consumes = WOFF2)
    @ResponseStatus(HttpStatus.CREATED)
    FontService.Font upload(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                            @RequestBody byte[] file) {
        return fonts.upload(token, tenantId, file);
    }

    @Operation(summary = "A stored file, for the Studio; never cached by shared caches")
    @ApiResponse(responseCode = "200", description = "The WOFF2 bytes", content = @io.swagger.v3.oas.annotations.media.Content(
            mediaType = WOFF2, schema = @io.swagger.v3.oas.annotations.media.Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "404", description = "No such font")
    @GetMapping(BASE + "/" + SHA)
    ResponseEntity<byte[]> read(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                                @PathVariable String sha256) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(WOFF2))
                .cacheControl(CacheControl.noStore().cachePrivate()).body(fonts.read(token, tenantId, sha256));
    }

    @Operation(summary = "Remove an unpublished file (design.manage)")
    @ApiResponse(responseCode = "204", description = "Removed")
    @ApiResponse(responseCode = "404", description = "No such font")
    @ApiResponse(responseCode = "409", description = "A published version names it")
    @DeleteMapping(BASE + "/" + SHA)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId,
                @PathVariable String sha256) {
        fonts.remove(token, tenantId, sha256);
    }
}
