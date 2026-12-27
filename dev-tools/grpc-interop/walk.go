package main

import (
	"context"
	"fmt"
	"time"

	identityv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/identity/v1"
	organizationv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/organization/v1"
	tenancyv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/tenancy/v1"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/metadata"
)

// walk calls every tenancy and organization operation once, in a tenant it creates: a generated message or a
// validated record without a reflection hint shows only in the native binary. The administrator doubles as the
// second person who is added and removed.
func walk(connection *grpc.ClientConnInterface, signedIn, asAdmin context.Context, userID string) {
	c := *connection
	identity := identityv1.NewIdentityServiceClient(c)
	registry := tenancyv1.NewTenantRegistryServiceClient(c)
	current := tenancyv1.NewCurrentTenantServiceClient(c)
	organizations := organizationv1.NewOrganizationServiceClient(c)
	workspaces := organizationv1.NewWorkspaceServiceClient(c)

	other, err := identity.GetMe(asAdmin, &identityv1.GetMeRequest{})
	expect("GetMe, second person", codes.OK, err)
	run := fmt.Sprintf("interop-%d", time.Now().UnixNano())

	made, err := registry.CreateTenant(asAdmin, &tenancyv1.CreateTenantRequest{
		IdempotencyKey: run, TenantKey: run, Name: "gRPC walk", OwnerUserId: userID})
	expect("CreateTenant", codes.OK, err)
	_, err = registry.CreateTenant(asAdmin, &tenancyv1.CreateTenantRequest{
		IdempotencyKey: run + "-b", TenantKey: "Not A Key", Name: "x", OwnerUserId: userID})
	expect("CreateTenant bad key", codes.InvalidArgument, err)
	tenant := made.GetTenant().GetId()
	_, err = registry.GetTenant(asAdmin, &tenancyv1.GetTenantRequest{TenantId: tenant})
	expect("GetTenant", codes.OK, err)
	_, err = registry.RenameTenant(asAdmin, &tenancyv1.RenameTenantRequest{TenantId: tenant, Name: " "})
	expect("RenameTenant blank", codes.InvalidArgument, err)
	_, err = registry.RenameTenant(asAdmin, &tenancyv1.RenameTenantRequest{TenantId: tenant, Name: "Walked"})
	expect("RenameTenant", codes.OK, err)
	_, err = registry.SuspendTenant(asAdmin, &tenancyv1.SuspendTenantRequest{TenantId: tenant})
	expect("SuspendTenant", codes.OK, err)
	_, err = registry.ActivateTenant(asAdmin, &tenancyv1.ActivateTenantRequest{TenantId: tenant})
	expect("ActivateTenant", codes.OK, err)
	_, err = registry.ListTenantMemberships(asAdmin, &tenancyv1.ListTenantMembershipsRequest{TenantId: tenant})
	expect("ListTenantMemberships", codes.OK, err)
	_, err = registry.ListAuditEvents(asAdmin, &tenancyv1.ListAuditEventsRequest{TenantId: tenant})
	expect("ListAuditEvents", codes.OK, err)

	in := metadata.AppendToOutgoingContext(signedIn, "x-tenant-id", tenant)
	_, err = current.GetCurrentTenant(in, &tenancyv1.GetCurrentTenantRequest{})
	expect("GetCurrentTenant", codes.OK, err)
	_, err = current.RenameCurrentTenant(in, &tenancyv1.RenameCurrentTenantRequest{})
	expect("RenameCurrentTenant blank", codes.InvalidArgument, err)
	_, err = current.RenameCurrentTenant(in, &tenancyv1.RenameCurrentTenantRequest{Name: "Ours"})
	expect("RenameCurrentTenant", codes.OK, err)
	_, err = current.LookupUser(in, &tenancyv1.LookupUserRequest{})
	expect("LookupUser blank", codes.InvalidArgument, err)
	_, err = current.LookupUser(in, &tenancyv1.LookupUserRequest{Email: "nobody@example.test"})
	expect("LookupUser nobody", codes.NotFound, err)
	_, err = current.AddMembership(in, &tenancyv1.AddMembershipRequest{UserId: other.GetUserId()})
	expect("AddMembership no role", codes.InvalidArgument, err)
	added, err := current.AddMembership(in, &tenancyv1.AddMembershipRequest{
		UserId: other.GetUserId(), Role: tenancyv1.TenantRole_TENANT_ROLE_MEMBER})
	expect("AddMembership", codes.OK, err)
	_, err = current.ListMemberships(in, &tenancyv1.ListMembershipsRequest{})
	expect("ListMemberships", codes.OK, err)
	_, err = current.ChangeMembershipRole(in, &tenancyv1.ChangeMembershipRoleRequest{
		MembershipId: added.GetMembership().GetId()})
	expect("ChangeMembershipRole no role", codes.InvalidArgument, err)
	_, err = current.ChangeMembershipRole(in, &tenancyv1.ChangeMembershipRoleRequest{
		MembershipId: added.GetMembership().GetId(), Role: tenancyv1.TenantRole_TENANT_ROLE_ADMIN})
	expect("ChangeMembershipRole", codes.OK, err)

	organization, err := organizations.CreateOrganization(in, &organizationv1.CreateOrganizationRequest{
		IdempotencyKey: run, Name: "Walk"})
	expect("CreateOrganization", codes.OK, err)
	org := organization.GetOrganization().GetId()
	_, err = organizations.RenameOrganization(in, &organizationv1.RenameOrganizationRequest{OrganizationId: org, Name: "Walked"})
	expect("RenameOrganization", codes.OK, err)
	_, err = organizations.SuspendOrganization(in, &organizationv1.SuspendOrganizationRequest{OrganizationId: org})
	expect("SuspendOrganization", codes.OK, err)
	_, err = organizations.ActivateOrganization(in, &organizationv1.ActivateOrganizationRequest{OrganizationId: org})
	expect("ActivateOrganization", codes.OK, err)
	workspace, err := organizations.CreateWorkspace(in, &organizationv1.CreateWorkspaceRequest{
		OrganizationId: org, IdempotencyKey: run + "-w", Name: "Desk"})
	expect("CreateWorkspace", codes.OK, err)
	ws := workspace.GetWorkspace().GetId()
	_, err = organizations.ListWorkspaces(in, &organizationv1.ListWorkspacesRequest{OrganizationId: org})
	expect("ListWorkspaces", codes.OK, err)

	_, err = organizations.AddOrganizationMembership(in, &organizationv1.AddOrganizationMembershipRequest{
		OrganizationId: org, UserId: other.GetUserId()})
	expect("AddOrganizationMembership no role", codes.InvalidArgument, err)
	orgMember, err := organizations.AddOrganizationMembership(in, &organizationv1.AddOrganizationMembershipRequest{
		OrganizationId: org, UserId: other.GetUserId(), Role: organizationv1.UnitRole_UNIT_ROLE_MEMBER})
	expect("AddOrganizationMembership", codes.OK, err)
	_, err = organizations.ListOrganizationMemberships(in, &organizationv1.ListOrganizationMembershipsRequest{OrganizationId: org})
	expect("ListOrganizationMemberships", codes.OK, err)
	_, err = organizations.ChangeOrganizationMembershipRole(in, &organizationv1.ChangeOrganizationMembershipRoleRequest{
		OrganizationId: org, MembershipId: orgMember.GetMembership().GetId(), Role: organizationv1.UnitRole_UNIT_ROLE_ADMIN})
	expect("ChangeOrganizationMembershipRole", codes.OK, err)

	wsMember, err := workspaces.AddWorkspaceMembership(in, &organizationv1.AddWorkspaceMembershipRequest{
		WorkspaceId: ws, UserId: other.GetUserId(), Role: organizationv1.UnitRole_UNIT_ROLE_MEMBER})
	expect("AddWorkspaceMembership", codes.OK, err)
	_, err = workspaces.ListWorkspaceMemberships(in, &organizationv1.ListWorkspaceMembershipsRequest{WorkspaceId: ws})
	expect("ListWorkspaceMemberships", codes.OK, err)
	_, err = workspaces.ChangeWorkspaceMembershipRole(in, &organizationv1.ChangeWorkspaceMembershipRoleRequest{
		WorkspaceId: ws, MembershipId: wsMember.GetMembership().GetId(), Role: organizationv1.UnitRole_UNIT_ROLE_ADMIN})
	expect("ChangeWorkspaceMembershipRole", codes.OK, err)
	// The second person is a member of the workspace; asAdmin carries their token
	_, err = workspaces.EnterWorkspace(metadata.AppendToOutgoingContext(asAdmin, "x-tenant-id", tenant),
		&organizationv1.EnterWorkspaceRequest{WorkspaceId: ws})
	expect("EnterWorkspace", codes.OK, err)
	_, err = workspaces.ListMyWorkspaces(in, &organizationv1.ListMyWorkspacesRequest{})
	expect("ListMyWorkspaces", codes.OK, err)
	_, err = workspaces.GetWorkspace(in, &organizationv1.GetWorkspaceRequest{WorkspaceId: ws})
	expect("GetWorkspace", codes.OK, err)
	_, err = workspaces.RenameWorkspace(in, &organizationv1.RenameWorkspaceRequest{WorkspaceId: ws, Name: "Desk 2"})
	expect("RenameWorkspace", codes.OK, err)
	_, err = workspaces.RevokeWorkspaceMembership(in, &organizationv1.RevokeWorkspaceMembershipRequest{
		WorkspaceId: ws, MembershipId: wsMember.GetMembership().GetId()})
	expect("RevokeWorkspaceMembership", codes.OK, err)
	_, err = organizations.RevokeOrganizationMembership(in, &organizationv1.RevokeOrganizationMembershipRequest{
		OrganizationId: org, MembershipId: orgMember.GetMembership().GetId()})
	expect("RevokeOrganizationMembership", codes.OK, err)
	_, err = workspaces.SuspendWorkspace(in, &organizationv1.SuspendWorkspaceRequest{WorkspaceId: ws})
	expect("SuspendWorkspace", codes.OK, err)
	_, err = workspaces.ActivateWorkspace(in, &organizationv1.ActivateWorkspaceRequest{WorkspaceId: ws})
	expect("ActivateWorkspace", codes.OK, err)
	_, err = workspaces.ArchiveWorkspace(in, &organizationv1.ArchiveWorkspaceRequest{WorkspaceId: ws})
	expect("ArchiveWorkspace", codes.OK, err)
	_, err = organizations.ArchiveOrganization(in, &organizationv1.ArchiveOrganizationRequest{OrganizationId: org})
	expect("ArchiveOrganization", codes.OK, err)
	_, err = current.RevokeMembership(in, &tenancyv1.RevokeMembershipRequest{MembershipId: added.GetMembership().GetId()})
	expect("RevokeMembership", codes.OK, err)
}
