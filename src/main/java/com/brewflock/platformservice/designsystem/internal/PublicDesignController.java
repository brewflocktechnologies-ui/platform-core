package com.brewflock.platformservice.designsystem.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;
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

    private static final CacheControl FRAME_ANCESTORS = CacheControl.maxAge(Duration.ofSeconds(30)).cachePublic();

    private final PublicDesignService designs;
    private final JsonMapper json;

    PublicDesignController(PublicDesignService designs, JsonMapper json) {
        this.designs = designs;
        this.json = json;
    }

    @Operation(summary = "The chat widget settings of a published design system, as {\"attributes\": {...}}; "
            + "attributes is null when the Studio never saved any, so the page's snippet applies; no token")
    @ApiResponse(responseCode = "200", description = "The settings, cached for a minute, with an ETag", content =
            @Content(mediaType = "application/json", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "304", description = "Unchanged")
    @ApiResponse(responseCode = "404", description = "Unknown, unpublished or removed")
    @GetMapping(BASE + "/embed/config")
    ResponseEntity<byte[]> embedConfig(@RequestParam(required = false, defaultValue = "") String system,
                                       @RequestHeader(value = "If-None-Match", required = false) String match) {
        var config = designs.embedConfig(system);
        if (config.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        var answer = new java.util.HashMap<String, Object>();
        answer.put("attributes", config.get().attributes());
        byte[] body = json.writeValueAsString(answer).getBytes(StandardCharsets.UTF_8);
        return etagged(body, match);
    }

    @Operation(summary = "Who may frame the chat panel of a design system, as {\"frameAncestors\": \"origin origin\"} "
            + "or 'none'; the origins are those of the tenant's enabled widget sites; no token")
    @ApiResponse(responseCode = "200", description = "The CSP source list, cached for 30 seconds", content =
            @Content(mediaType = "application/json", schema = @Schema(type = "string", format = "binary")))
    @GetMapping(BASE + "/embed/frame-ancestors")
    ResponseEntity<byte[]> frameAncestors(@RequestParam(required = false) String system) {
        var origins = designs.frameAncestors(system);
        String value = origins.isEmpty() ? "'none'" : String.join(" ", origins);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(FRAME_ANCESTORS)
                .header("X-Content-Type-Options", "nosniff")
                .body(json.writeValueAsString(Map.of("frameAncestors", value)).getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseEntity<byte[]> etagged(byte[] body, String match) {
        String digest = Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(body)).substring(0, 22);
        String etag = "\"" + digest + "\"";
        var response = ResponseEntity.status(etag.equals(match) ? HttpStatus.NOT_MODIFIED : HttpStatus.OK)
                .contentType(MediaType.APPLICATION_JSON).cacheControl(POINTER).eTag(etag)
                .header("X-Content-Type-Options", "nosniff");
        return etag.equals(match) ? response.build() : response.body(body);
    }

    private static byte[] sha256(byte[] body) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(body);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
