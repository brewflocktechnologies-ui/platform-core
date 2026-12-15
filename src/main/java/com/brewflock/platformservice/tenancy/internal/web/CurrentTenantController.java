package com.brewflock.platformservice.tenancy.internal.web;

import com.brewflock.platformservice.tenancy.internal.TenantMembers;
import com.brewflock.platformservice.tenancy.internal.domain.MemberRole;
import com.brewflock.platformservice.tenancy.internal.web.Responses.MembershipResponse;
import com.brewflock.platformservice.tenancy.internal.web.Responses.TenantResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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

import java.util.UUID;

/**
 * Work inside the tenant named by X-Tenant-ID. The header only selects: every call verifies the caller's
 * active membership and permission in the database.
 */
@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearer")
class CurrentTenantController {

    static final String TENANT_HEADER = "X-Tenant-ID";

    record RenameRequest(@NotBlank @Size(max = 200) String name) {
    }

    record AddMembershipRequest(@NotNull UUID userId, @NotNull MemberRole role) {
    }

    record ChangeRoleRequest(@NotNull MemberRole role) {
    }

    private final TenantMembers members;

    CurrentTenantController(TenantMembers members) {
        this.members = members;
    }

    @Operation(summary = "The selected tenant")
    @GetMapping("/tenant")
    TenantResponse current(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT_HEADER) UUID tenantId) {
        return TenantResponse.of(members.current(token, tenantId));
    }

    @Operation(summary = "Rename the selected tenant (owners)")
    @PatchMapping("/tenant")
    TenantResponse rename(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT_HEADER) UUID tenantId,
                          @Valid @RequestBody RenameRequest request) {
        return TenantResponse.of(members.rename(token, tenantId, request.name()));
    }

    @Operation(summary = "Members of the selected tenant")
    @GetMapping("/memberships")
    TenantMembers.Page<MembershipResponse> list(@AuthenticationPrincipal Jwt token,
                                                @RequestHeader(TENANT_HEADER) UUID tenantId,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Responses.page(members.list(token, tenantId, page, size), MembershipResponse::of);
    }

    @Operation(summary = "Find a user by their whole e-mail address, to add them")
    @ApiResponse(responseCode = "200", description = "The active user")
    @ApiResponse(responseCode = "404", description = "No active user has that address")
    @GetMapping("/memberships/lookup")
    Responses.UserResponse lookup(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT_HEADER) UUID tenantId,
                                  @RequestParam @NotBlank @Size(max = 254) String email) {
        return members.lookup(token, tenantId, email)
                .map(p -> new Responses.UserResponse(p.id(), p.displayName(), p.email()))
                .orElseThrow(() -> new com.brewflock.platformservice.problem.DomainException(
                        com.brewflock.platformservice.problem.DomainException.Kind.NOT_FOUND, "No such user"));
    }

    @Operation(summary = "Add a member who has signed in before")
    @PostMapping("/memberships")
    MembershipResponse add(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT_HEADER) UUID tenantId,
                           @Valid @RequestBody AddMembershipRequest request) {
        return MembershipResponse.of(members.add(token, tenantId, request.userId(), request.role()));
    }

    @Operation(summary = "Change a member's role")
    @PatchMapping("/memberships/{membershipId}")
    MembershipResponse changeRole(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT_HEADER) UUID tenantId,
                                  @PathVariable UUID membershipId, @Valid @RequestBody ChangeRoleRequest request) {
        return MembershipResponse.of(members.changeRole(token, tenantId, membershipId, request.role()));
    }

    @Operation(summary = "Revoke a membership: it takes effect on the member's next request")
    @DeleteMapping("/memberships/{membershipId}")
    MembershipResponse revoke(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT_HEADER) UUID tenantId,
                              @PathVariable UUID membershipId) {
        return MembershipResponse.of(members.revoke(token, tenantId, membershipId));
    }
}
