package com.brewflock.platformservice.organization.internal;

import com.brewflock.contracts.organization.v1.ActivateWorkspaceRequest;
import com.brewflock.contracts.organization.v1.ActivateWorkspaceResponse;
import com.brewflock.contracts.organization.v1.AddWorkspaceMembershipRequest;
import com.brewflock.contracts.organization.v1.AddWorkspaceMembershipResponse;
import com.brewflock.contracts.organization.v1.ArchiveWorkspaceRequest;
import com.brewflock.contracts.organization.v1.ArchiveWorkspaceResponse;
import com.brewflock.contracts.organization.v1.ChangeWorkspaceMembershipRoleRequest;
import com.brewflock.contracts.organization.v1.ChangeWorkspaceMembershipRoleResponse;
import com.brewflock.contracts.organization.v1.EnterWorkspaceRequest;
import com.brewflock.contracts.organization.v1.EnterWorkspaceResponse;
import com.brewflock.contracts.organization.v1.GetWorkspaceRequest;
import com.brewflock.contracts.organization.v1.GetWorkspaceResponse;
import com.brewflock.contracts.organization.v1.ListMyWorkspacesRequest;
import com.brewflock.contracts.organization.v1.ListMyWorkspacesResponse;
import com.brewflock.contracts.organization.v1.ListWorkspaceMembershipsRequest;
import com.brewflock.contracts.organization.v1.ListWorkspaceMembershipsResponse;
import com.brewflock.contracts.organization.v1.RenameWorkspaceRequest;
import com.brewflock.contracts.organization.v1.RenameWorkspaceResponse;
import com.brewflock.contracts.organization.v1.RevokeWorkspaceMembershipRequest;
import com.brewflock.contracts.organization.v1.RevokeWorkspaceMembershipResponse;
import com.brewflock.contracts.organization.v1.SuspendWorkspaceRequest;
import com.brewflock.contracts.organization.v1.SuspendWorkspaceResponse;
import com.brewflock.contracts.organization.v1.WorkspaceServiceGrpc;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

/** {@link WorkspaceController} over gRPC, with the same constraints. */
@Service
class WorkspaceGrpcService extends WorkspaceServiceGrpc.WorkspaceServiceImplBase {

    private final Organizations organizations;
    private final Memberships memberships;
    private final GrpcRequests requests;

    WorkspaceGrpcService(Organizations organizations, Memberships memberships, GrpcRequests requests) {
        this.organizations = organizations;
        this.memberships = memberships;
        this.requests = requests;
    }

    @Override
    public void listMyWorkspaces(ListMyWorkspacesRequest request, StreamObserver<ListMyWorkspacesResponse> observer) {
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var page = organizations.ownWorkspaces(requests.token(), requests.tenant(), paging.page(),
                paging.size());
        var response = ListMyWorkspacesResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(item -> response.addItems(OrganizationProto.workspace(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void getWorkspace(GetWorkspaceRequest request, StreamObserver<GetWorkspaceResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        GrpcRequests.reply(observer, GetWorkspaceResponse.newBuilder()
                .setWorkspace(OrganizationProto.workspace(organizations.workspace(requests.token(), requests.tenant(), id))).build());
    }

    @Override
    public void enterWorkspace(EnterWorkspaceRequest request, StreamObserver<EnterWorkspaceResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var context = organizations.enter(requests.token(), requests.tenant(), id);
        GrpcRequests.reply(observer, EnterWorkspaceResponse.newBuilder()
                .setWorkspaceId(context.workspaceId().toString())
                .setOrganizationId(context.organizationId().toString())
                .setUserId(context.userId().toString())
                .addAllPermissions(context.permissions().stream().sorted().toList()).build());
    }

    @Override
    public void renameWorkspace(RenameWorkspaceRequest request, StreamObserver<RenameWorkspaceResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var body = requests.valid(new OrganizationController.NameRequest(request.getName()));
        var unit = organizations.renameWorkspace(requests.token(), requests.tenant(), id, body.name());
        GrpcRequests.reply(observer, RenameWorkspaceResponse.newBuilder().setWorkspace(OrganizationProto.workspace(unit)).build());
    }

    @Override
    public void suspendWorkspace(SuspendWorkspaceRequest request, StreamObserver<SuspendWorkspaceResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var unit = organizations.moveWorkspace(requests.token(), requests.tenant(), id, Status.SUSPENDED);
        GrpcRequests.reply(observer, SuspendWorkspaceResponse.newBuilder().setWorkspace(OrganizationProto.workspace(unit)).build());
    }

    @Override
    public void activateWorkspace(ActivateWorkspaceRequest request, StreamObserver<ActivateWorkspaceResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var unit = organizations.moveWorkspace(requests.token(), requests.tenant(), id, Status.ACTIVE);
        GrpcRequests.reply(observer, ActivateWorkspaceResponse.newBuilder().setWorkspace(OrganizationProto.workspace(unit)).build());
    }

    @Override
    public void archiveWorkspace(ArchiveWorkspaceRequest request, StreamObserver<ArchiveWorkspaceResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var unit = organizations.moveWorkspace(requests.token(), requests.tenant(), id, Status.ARCHIVED);
        GrpcRequests.reply(observer, ArchiveWorkspaceResponse.newBuilder().setWorkspace(OrganizationProto.workspace(unit)).build());
    }

    @Override
    public void listWorkspaceMemberships(ListWorkspaceMembershipsRequest request, StreamObserver<ListWorkspaceMembershipsResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var page = memberships.list(Level.WORKSPACE, requests.token(), requests.tenant(), id,
                paging.page(), paging.size());
        var response = ListWorkspaceMembershipsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(item -> response.addItems(OrganizationProto.member(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void addWorkspaceMembership(AddWorkspaceMembershipRequest request, StreamObserver<AddWorkspaceMembershipResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var body = requests.valid(new OrganizationController.AddMemberRequest(
                requests.id("user_id", request.getUserId()), OrganizationProto.role(request.getRole())));
        var member = memberships.add(Level.WORKSPACE, requests.token(), requests.tenant(), id,
                body.userId(), body.role());
        GrpcRequests.reply(observer, AddWorkspaceMembershipResponse.newBuilder().setMembership(OrganizationProto.member(member)).build());
    }

    @Override
    public void changeWorkspaceMembershipRole(ChangeWorkspaceMembershipRoleRequest request, StreamObserver<ChangeWorkspaceMembershipRoleResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var membershipId = requests.id("membership_id", request.getMembershipId());
        var body = requests.valid(new OrganizationController.RoleRequest(
                OrganizationProto.role(request.getRole())));
        var member = memberships.changeRole(Level.WORKSPACE, requests.token(), requests.tenant(), id,
                membershipId, body.role());
        GrpcRequests.reply(observer, ChangeWorkspaceMembershipRoleResponse.newBuilder().setMembership(OrganizationProto.member(member)).build());
    }

    @Override
    public void revokeWorkspaceMembership(RevokeWorkspaceMembershipRequest request, StreamObserver<RevokeWorkspaceMembershipResponse> observer) {
        var id = requests.id("workspace_id", request.getWorkspaceId());
        var membershipId = requests.id("membership_id", request.getMembershipId());
        var member = memberships.revoke(Level.WORKSPACE, requests.token(), requests.tenant(), id, membershipId);
        GrpcRequests.reply(observer, RevokeWorkspaceMembershipResponse.newBuilder().setMembership(OrganizationProto.member(member)).build());
    }
}
