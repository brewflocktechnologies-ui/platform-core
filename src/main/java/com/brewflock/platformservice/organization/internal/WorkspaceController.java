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

import com.brewflock.platformservice.organization.internal.OrganizationController.AddMemberRequest;
import com.brewflock.platformservice.organization.internal.OrganizationController.NameRequest;
import com.brewflock.platformservice.organization.internal.OrganizationController.RoleRequest;
import com.brewflock.platformservice.organization.internal.Responses.MemberResponse;
import com.brewflock.platformservice.organization.internal.Responses.WorkspaceResponse;

import static com.brewflock.platformservice.organization.internal.OrganizationController.TENANT;

/** Workspaces of the tenant named by X-Tenant-ID. */
@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearer")
class WorkspaceController {

    private final Organizations organizations;
    private final Memberships memberships;

    WorkspaceController(Organizations organizations, Memberships memberships) {
        this.organizations = organizations;
        this.memberships = memberships;
    }

    @Operation(summary = "The caller's own workspaces in this tenant")
    @GetMapping("/me/workspaces")
    Page<WorkspaceResponse> mine(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Responses.page(organizations.ownWorkspaces(token, tenantId, page, size), WorkspaceResponse::of);
    }

    @GetMapping("/workspaces/{workspaceId}")
    WorkspaceResponse get(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                          @PathVariable UUID workspaceId) {
        return WorkspaceResponse.of(organizations.workspace(token, tenantId, workspaceId));
    }

    @Operation(summary = "Enter the workspace: explicit membership only")
    @GetMapping("/workspaces/{workspaceId}/context")
    Organizations.WorkspaceContext enter(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                         @PathVariable UUID workspaceId) {
        return organizations.enter(token, tenantId, workspaceId);
    }

    @PatchMapping("/workspaces/{workspaceId}")
    WorkspaceResponse rename(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                             @PathVariable UUID workspaceId, @Valid @RequestBody NameRequest request) {
        return WorkspaceResponse.of(organizations.renameWorkspace(token, tenantId, workspaceId, request.name()));
    }

    @PostMapping("/workspaces/{workspaceId}/suspend")
    WorkspaceResponse suspend(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                              @PathVariable UUID workspaceId) {
        return move(token, tenantId, workspaceId, Status.SUSPENDED);
    }

    @PostMapping("/workspaces/{workspaceId}/activate")
    WorkspaceResponse activate(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                               @PathVariable UUID workspaceId) {
        return move(token, tenantId, workspaceId, Status.ACTIVE);
    }

    @Operation(summary = "Archive for good")
    @PostMapping("/workspaces/{workspaceId}/archive")
    WorkspaceResponse archive(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                              @PathVariable UUID workspaceId) {
        return move(token, tenantId, workspaceId, Status.ARCHIVED);
    }

    private WorkspaceResponse move(Jwt token, UUID tenantId, UUID workspaceId, Status next) {
        return WorkspaceResponse.of(organizations.moveWorkspace(token, tenantId, workspaceId, next));
    }

    @GetMapping("/workspaces/{workspaceId}/memberships")
    Page<MemberResponse> members(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                 @PathVariable UUID workspaceId,
                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Responses.page(
                memberships.list(Level.WORKSPACE, token, tenantId, workspaceId, page, size), MemberResponse::of);
    }

    @PostMapping("/workspaces/{workspaceId}/memberships")
    MemberResponse add(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                       @PathVariable UUID workspaceId, @Valid @RequestBody AddMemberRequest request) {
        return MemberResponse.of(memberships.add(Level.WORKSPACE, token, tenantId, workspaceId,
                request.userId(), request.role()));
    }

    @PatchMapping("/workspaces/{workspaceId}/memberships/{membershipId}")
    MemberResponse changeRole(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                              @PathVariable UUID workspaceId, @PathVariable UUID membershipId,
                              @Valid @RequestBody RoleRequest request) {
        return MemberResponse.of(memberships.changeRole(Level.WORKSPACE, token, tenantId, workspaceId,
                membershipId, request.role()));
    }

    @DeleteMapping("/workspaces/{workspaceId}/memberships/{membershipId}")
    MemberResponse revoke(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                          @PathVariable UUID workspaceId, @PathVariable UUID membershipId) {
        return MemberResponse.of(memberships.revoke(Level.WORKSPACE, token, tenantId, workspaceId, membershipId));
    }
}
