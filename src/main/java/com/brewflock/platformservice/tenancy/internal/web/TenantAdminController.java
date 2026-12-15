package com.brewflock.platformservice.tenancy.internal.web;

import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.tenancy.internal.TenantMembers;
import com.brewflock.platformservice.tenancy.internal.TenantRegistry;
import com.brewflock.platformservice.tenancy.internal.domain.TenantStatus;
import com.brewflock.platformservice.tenancy.internal.web.Responses.TenantResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

/** Tenant lifecycle. SecurityConfig allows these paths to platform administrators only. */
@RestController
@RequestMapping("/api/v1/tenants")
@SecurityRequirement(name = "bearer")
class TenantAdminController {

    record CreateTenantRequest(@NotNull @Pattern(regexp = "^[a-z][a-z0-9-]{2,62}$") String tenantKey,
                               @NotBlank @Size(max = 200) String name,
                               @NotNull UUID ownerUserId) {
    }

    record UpdateTenantRequest(@NotBlank @Size(max = 200) String name) {
    }

    private final TenantRegistry registry;
    private final IdentityFacade identity;

    TenantAdminController(TenantRegistry registry, IdentityFacade identity) {
        this.registry = registry;
        this.identity = identity;
    }

    @Operation(summary = "Create a tenant with its first owner")
    @ApiResponse(responseCode = "201", description = "Created and active")
    @ApiResponse(responseCode = "200", description = "This Idempotency-Key already created it")
    @ApiResponse(responseCode = "409", description = "The tenant key is taken")
    @ApiResponse(responseCode = "422", description = "Unknown owner, or the key was used for another request")
    @PostMapping
    ResponseEntity<TenantResponse> create(@AuthenticationPrincipal Jwt token,
                                          @RequestHeader("Idempotency-Key") @Size(min = 8, max = 128) String key,
                                          @Valid @RequestBody CreateTenantRequest request) {
        var result = registry.provision(identity.resolve(token).userId(), key, request.tenantKey(), request.name(),
                request.ownerUserId());
        var body = TenantResponse.of(result.tenant());
        return result.created()
                ? ResponseEntity.created(URI.create("/api/v1/tenants/" + body.id())).body(body)
                : ResponseEntity.ok(body);
    }

    @Operation(summary = "The tenant registry: every tenant, newest first")
    @ApiResponse(responseCode = "200", description = "items: id, tenantKey, name, status, createdAt, activeMembers, plan; page, size, total")
    @ApiResponse(responseCode = "400", description = "Invalid page, size or status")
    @GetMapping
    TenantMembers.Page<TenantRegistry.TenantSummary> list(@AuthenticationPrincipal Jwt token,
                                                          @RequestParam(required = false) @Size(max = 100) String q,
                                                          @RequestParam(required = false) TenantStatus status,
                                                          @RequestParam(defaultValue = "0") @Min(0) int page,
                                                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        identity.resolve(token);
        return registry.list(q, status, page, size);
    }

    @Operation(summary = "Members of a tenant with name and e-mail")
    @ApiResponse(responseCode = "200", description = "items, page, size, total")
    @ApiResponse(responseCode = "404", description = "No such tenant")
    @GetMapping("/{tenantId}/memberships")
    TenantMembers.Page<TenantRegistry.MemberDetail> members(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId,
                                                            @RequestParam(defaultValue = "0") @Min(0) int page,
                                                            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        identity.resolve(token);
        return registry.members(tenantId, page, size);
    }

    @Operation(summary = "The audit trail of a tenant, newest first")
    @ApiResponse(responseCode = "200", description = "items, page, size, total")
    @ApiResponse(responseCode = "404", description = "No such tenant")
    @GetMapping("/{tenantId}/audit")
    TenantMembers.Page<TenantRegistry.AuditEntry> audit(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId,
                                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                                        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        identity.resolve(token);
        return registry.audit(tenantId, page, size);
    }

    @Operation(summary = "Look up a tenant")
    @GetMapping("/{tenantId}")
    TenantResponse get(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId) {
        identity.resolve(token);
        return TenantResponse.of(registry.get(tenantId));
    }

    @Operation(summary = "Rename a tenant")
    @PatchMapping("/{tenantId}")
    TenantResponse update(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId,
                          @Valid @RequestBody UpdateTenantRequest request) {
        return TenantResponse.of(registry.rename(identity.resolve(token).userId(), tenantId, request.name()));
    }

    @Operation(summary = "Suspend a tenant: its members lose access at once")
    @PostMapping("/{tenantId}/suspend")
    TenantResponse suspend(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId) {
        return TenantResponse.of(registry.suspend(identity.resolve(token).userId(), tenantId));
    }

    @Operation(summary = "Reactivate a suspended tenant")
    @PostMapping("/{tenantId}/activate")
    TenantResponse activate(@AuthenticationPrincipal Jwt token, @PathVariable UUID tenantId) {
        return TenantResponse.of(registry.activate(identity.resolve(token).userId(), tenantId));
    }
}
