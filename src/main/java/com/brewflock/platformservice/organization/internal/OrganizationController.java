package com.brewflock.platformservice.organization.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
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

import com.brewflock.platformservice.organization.internal.Responses.MemberResponse;
import com.brewflock.platformservice.organization.internal.Responses.OrganizationResponse;
import com.brewflock.platformservice.organization.internal.Responses.WorkspaceResponse;

/** Organizations of the tenant named by X-Tenant-ID, their members and their workspaces. */
@RestController
@RequestMapping("/api/v1/organizations")
@SecurityRequirement(name = "bearer")
class OrganizationController {

    static final String TENANT = "X-Tenant-ID";
    static final String KEY = "Idempotency-Key";

    record NameRequest(@NotBlank @Size(max = 200) String name) {
    }

    record AddMemberRequest(@NotNull UUID userId, @NotNull Role role) {
    }

    record RoleRequest(@NotNull Role role) {
    }

    private final Organizations organizations;
    private final Memberships memberships;

    OrganizationController(Organizations organizations, Memberships memberships) {
        this.organizations = organizations;
        this.memberships = memberships;
    }

    @Operation(summary = "Organizations the caller may see")
    @GetMapping
    Page<OrganizationResponse> list(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                    @RequestParam(defaultValue = "0") @Min(0) int page,
                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Responses.page(organizations.organizations(token, tenantId, page, size), OrganizationResponse::of);
    }

    @Operation(summary = "Create an organization")
    @PostMapping
    ResponseEntity<OrganizationResponse> create(@AuthenticationPrincipal Jwt token,
                                                @RequestHeader(TENANT) UUID tenantId,
                                                @RequestHeader(KEY) @Size(min = 8, max = 128) String key,
                                                @Valid @RequestBody NameRequest request) {
        var result = organizations.createOrganization(token, tenantId, key, request.name());
        var body = OrganizationResponse.of(result.unit());
        return result.created()
                ? ResponseEntity.created(URI.create("/api/v1/organizations/" + body.id())).body(body)
                : ResponseEntity.ok(body);
    }

    @GetMapping("/{organizationId}")
    OrganizationResponse get(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                             @PathVariable UUID organizationId) {
        return OrganizationResponse.of(organizations.organization(token, tenantId, organizationId));
    }

    @PatchMapping("/{organizationId}")
    OrganizationResponse rename(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                @PathVariable UUID organizationId, @Valid @RequestBody NameRequest request) {
        return OrganizationResponse.of(
                organizations.renameOrganization(token, tenantId, organizationId, request.name()));
    }

    @PostMapping("/{organizationId}/suspend")
    OrganizationResponse suspend(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                 @PathVariable UUID organizationId) {
        return move(token, tenantId, organizationId, Status.SUSPENDED);
    }

    @PostMapping("/{organizationId}/activate")
    OrganizationResponse activate(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                  @PathVariable UUID organizationId) {
        return move(token, tenantId, organizationId, Status.ACTIVE);
    }

    @Operation(summary = "Archive for good")
    @PostMapping("/{organizationId}/archive")
    OrganizationResponse archive(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                 @PathVariable UUID organizationId) {
        return move(token, tenantId, organizationId, Status.ARCHIVED);
    }

    private OrganizationResponse move(Jwt token, UUID tenantId, UUID organizationId, Status next) {
        return OrganizationResponse.of(organizations.moveOrganization(token, tenantId, organizationId, next));
    }

    @GetMapping("/{organizationId}/memberships")
    Page<MemberResponse> members(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                 @PathVariable UUID organizationId,
                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Responses.page(
                memberships.list(Level.ORGANIZATION, token, tenantId, organizationId, page, size), MemberResponse::of);
    }

    @PostMapping("/{organizationId}/memberships")
    MemberResponse add(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                       @PathVariable UUID organizationId, @Valid @RequestBody AddMemberRequest request) {
        return MemberResponse.of(memberships.add(Level.ORGANIZATION, token, tenantId, organizationId,
                request.userId(), request.role()));
    }

    @PatchMapping("/{organizationId}/memberships/{membershipId}")
    MemberResponse changeRole(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                              @PathVariable UUID organizationId, @PathVariable UUID membershipId,
                              @Valid @RequestBody RoleRequest request) {
        return MemberResponse.of(memberships.changeRole(Level.ORGANIZATION, token, tenantId, organizationId,
                membershipId, request.role()));
    }

    @Operation(summary = "Revoke, with the user's memberships of its workspaces")
    @DeleteMapping("/{organizationId}/memberships/{membershipId}")
    MemberResponse revoke(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                          @PathVariable UUID organizationId, @PathVariable UUID membershipId) {
        return MemberResponse.of(
                memberships.revoke(Level.ORGANIZATION, token, tenantId, organizationId, membershipId));
    }

    @GetMapping("/{organizationId}/workspaces")
    Page<WorkspaceResponse> workspaces(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                       @PathVariable UUID organizationId,
                                       @RequestParam(defaultValue = "0") @Min(0) int page,
                                       @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Responses.page(
                organizations.workspaces(token, tenantId, organizationId, page, size), WorkspaceResponse::of);
    }

    @PostMapping("/{organizationId}/workspaces")
    ResponseEntity<WorkspaceResponse> createWorkspace(@AuthenticationPrincipal Jwt token,
                                                      @RequestHeader(TENANT) UUID tenantId,
                                                      @RequestHeader(KEY) @Size(min = 8, max = 128) String key,
                                                      @PathVariable UUID organizationId,
                                                      @Valid @RequestBody NameRequest request) {
        var result = organizations.createWorkspace(token, tenantId, organizationId, key, request.name());
        var body = WorkspaceResponse.of(result.unit());
        return result.created()
                ? ResponseEntity.created(URI.create("/api/v1/workspaces/" + body.id())).body(body)
                : ResponseEntity.ok(body);
    }
}
