package com.brewflock.platformservice.designsystem.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/**
 * Published design systems for any website, with no token (the {@code /api/v1/public/**} chain). The cache headers are
 * set here so that Spring Security does not add {@code no-cache}: published files never change, the pointer is read
 * again after a minute, and a stale pointer may be served for ten more while it is fetched.
 */
@RestController
class PublicDesignController {

    private static final String BASE = "/api/v1/public";
    private static final String FILE_NAME = "(tokens.css|tokens.json|manifest.json)";

    private static final CacheControl IMMUTABLE = CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable();
    private static final CacheControl POINTER = CacheControl.maxAge(Duration.ofSeconds(60)).cachePublic()
            .staleWhileRevalidate(Duration.ofSeconds(600));

    private final PublicDesignService designs;

    PublicDesignController(PublicDesignService designs) {
        this.designs = designs;
    }

    @Operation(summary = "The current published version of a design system, as {\"version\": \"...\"}; no token")
    @ApiResponse(responseCode = "200", description = "The pointer, cached for a minute", content = @Content(
            mediaType = "application/json", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "404", description = "Unknown, unpublished or removed")
    @GetMapping(BASE + "/ds/{systemId}/current.json")
    ResponseEntity<byte[]> current(@PathVariable String systemId) {
        return answer(designs.current(systemId).map(version -> "{\"version\":\"" + version + "\"}\n"),
                "application/json; charset=utf-8", POINTER);
    }

    @Operation(summary = "A file of a published version (tokens.css, tokens.json or manifest.json); no token")
    @ApiResponse(responseCode = "200", description = "The file, byte for byte, cached for a year", content = @Content(
            mediaType = "text/css", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "404", description = "Unknown, unpublished or removed")
    @GetMapping(BASE + "/ds/{systemId}/{version}/{file}")
    ResponseEntity<byte[]> artifact(@PathVariable String systemId, @PathVariable String version,
                                    @PathVariable String file) {
        Optional<PublicDesignService.Artifact> artifact = PublicDesignService.Artifact.of(file);
        if (artifact.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return answer(designs.artifact(systemId, version, artifact.get()), artifact.get().contentType, IMMUTABLE);
    }

    @Operation(summary = "A published font of a tenant, named by its SHA-256 (<hash>.woff2); no token")
    @ApiResponse(responseCode = "200", description = "The WOFF2 bytes, cached for a year", content = @Content(
            mediaType = "font/woff2", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "404", description = "Unknown or not published")
    @GetMapping(BASE + "/fonts/{tenantKey}/{file}")
    ResponseEntity<byte[]> font(@PathVariable String tenantKey, @PathVariable String file) {
        if (!file.endsWith(".woff2")) {
            return ResponseEntity.notFound().build();
        }
        return designs.font(tenantKey, file.substring(0, file.length() - ".woff2".length()))
                .map(bytes -> ResponseEntity.ok().contentType(MediaType.parseMediaType("font/woff2"))
                        .cacheControl(IMMUTABLE).header("X-Content-Type-Options", "nosniff").body(bytes))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private static ResponseEntity<byte[]> answer(Optional<String> body, String contentType, CacheControl cache) {
        return body.map(text -> ResponseEntity.ok().contentType(MediaType.parseMediaType(contentType))
                        .cacheControl(cache).header("X-Content-Type-Options", "nosniff")
                        .body(text.getBytes(StandardCharsets.UTF_8)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
