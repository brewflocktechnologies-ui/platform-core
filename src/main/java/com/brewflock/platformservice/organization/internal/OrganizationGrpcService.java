package com.brewflock.platformservice.organization.internal;

import com.brewflock.contracts.organization.v1.CreateOrganizationRequest;
import com.brewflock.contracts.organization.v1.CreateOrganizationResponse;
import com.brewflock.contracts.organization.v1.GetOrganizationRequest;
import com.brewflock.contracts.organization.v1.GetOrganizationResponse;
import com.brewflock.contracts.organization.v1.ListOrganizationsRequest;
import com.brewflock.contracts.organization.v1.ListOrganizationsResponse;
import com.brewflock.contracts.organization.v1.RenameOrganizationRequest;
import com.brewflock.contracts.organization.v1.RenameOrganizationResponse;
import com.brewflock.contracts.organization.v1.SuspendOrganizationRequest;
import com.brewflock.contracts.organization.v1.SuspendOrganizationResponse;
import com.brewflock.contracts.organization.v1.ActivateOrganizationRequest;
import com.brewflock.contracts.organization.v1.ActivateOrganizationResponse;
import com.brewflock.contracts.organization.v1.ArchiveOrganizationRequest;
import com.brewflock.contracts.organization.v1.ArchiveOrganizationResponse;
import com.brewflock.contracts.organization.v1.ListWorkspacesRequest;
import com.brewflock.contracts.organization.v1.ListWorkspacesResponse;
import com.brewflock.contracts.organization.v1.CreateWorkspaceRequest;
import com.brewflock.contracts.organization.v1.CreateWorkspaceResponse;
import com.brewflock.contracts.organization.v1.AddOrganizationMembershipRequest;
import com.brewflock.contracts.organization.v1.AddOrganizationMembershipResponse;
import com.brewflock.contracts.organization.v1.ChangeOrganizationMembershipRoleRequest;
import com.brewflock.contracts.organization.v1.ChangeOrganizationMembershipRoleResponse;
import com.brewflock.contracts.organization.v1.ListOrganizationMembershipsRequest;
import com.brewflock.contracts.organization.v1.ListOrganizationMembershipsResponse;
import com.brewflock.contracts.organization.v1.RevokeOrganizationMembershipRequest;
import com.brewflock.contracts.organization.v1.RevokeOrganizationMembershipResponse;
import com.brewflock.contracts.organization.v1.OrganizationServiceGrpc;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.stub.StreamObserver;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/** {@link OrganizationController} over gRPC, with the same constraints. */
@Service
// The native binary checks nothing on a validated record it has no hint for
@RegisterReflectionForBinding({OrganizationController.NameRequest.class, OrganizationController.AddMemberRequest.class,
        OrganizationController.RoleRequest.class})
class OrganizationGrpcService extends OrganizationServiceGrpc.OrganizationServiceImplBase {

    private final Organizations organizations;
    private final Memberships memberships;
    private final GrpcRequests requests;

    OrganizationGrpcService(Organizations organizations, Memberships memberships, GrpcRequests requests) {
        this.organizations = organizations;
        this.memberships = memberships;
        this.requests = requests;
    }

    @Override
    public void listOrganizations(ListOrganizationsRequest request,
                                  StreamObserver<ListOrganizationsResponse> observer) {
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var page = organizations.organizations(requests.token(), requests.tenant(), paging.page(), paging.size());
        var response = ListOrganizationsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(unit -> response.addItems(OrganizationProto.organization(unit)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void getOrganization(GetOrganizationRequest request, StreamObserver<GetOrganizationResponse> observer) {
        var unit = organizations.organization(requests.token(), requests.tenant(),
                requests.id("organization_id", request.getOrganizationId()));
        GrpcRequests.reply(observer,
                GetOrganizationResponse.newBuilder().setOrganization(OrganizationProto.organization(unit)).build());
    }

    @Override
    public void createOrganization(CreateOrganizationRequest request,
                                   StreamObserver<CreateOrganizationResponse> observer) {
        var key = requests.valid(new GrpcRequests.IdempotencyKey(request.getIdempotencyKey()));
        var body = requests.valid(new OrganizationController.NameRequest(request.getName()));
        var result = organizations.createOrganization(requests.token(), requests.tenant(), key.idempotencyKey(),
                body.name());
        GrpcRequests.reply(observer, CreateOrganizationResponse.newBuilder()
                .setOrganization(OrganizationProto.organization(result.unit()))
                .setCreated(result.created())
                .build());
    }

    @Override
    public void renameOrganization(RenameOrganizationRequest request, StreamObserver<RenameOrganizationResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var body = requests.valid(new OrganizationController.NameRequest(request.getName()));
        var unit = organizations.renameOrganization(requests.token(), requests.tenant(), id, body.name());
        GrpcRequests.reply(observer, RenameOrganizationResponse.newBuilder().setOrganization(OrganizationProto.organization(unit)).build());
    }

    @Override
    public void suspendOrganization(SuspendOrganizationRequest request, StreamObserver<SuspendOrganizationResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var unit = organizations.moveOrganization(requests.token(), requests.tenant(), id, Status.SUSPENDED);
        GrpcRequests.reply(observer, SuspendOrganizationResponse.newBuilder().setOrganization(OrganizationProto.organization(unit)).build());
    }

    @Override
    public void activateOrganization(ActivateOrganizationRequest request, StreamObserver<ActivateOrganizationResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var unit = organizations.moveOrganization(requests.token(), requests.tenant(), id, Status.ACTIVE);
        GrpcRequests.reply(observer, ActivateOrganizationResponse.newBuilder().setOrganization(OrganizationProto.organization(unit)).build());
    }

    @Override
    public void archiveOrganization(ArchiveOrganizationRequest request, StreamObserver<ArchiveOrganizationResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var unit = organizations.moveOrganization(requests.token(), requests.tenant(), id, Status.ARCHIVED);
        GrpcRequests.reply(observer, ArchiveOrganizationResponse.newBuilder().setOrganization(OrganizationProto.organization(unit)).build());
    }

    @Override
    public void listOrganizationMemberships(ListOrganizationMembershipsRequest request, StreamObserver<ListOrganizationMembershipsResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var page = memberships.list(Level.ORGANIZATION, requests.token(), requests.tenant(), id,
                paging.page(), paging.size());
        var response = ListOrganizationMembershipsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(item -> response.addItems(OrganizationProto.member(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void addOrganizationMembership(AddOrganizationMembershipRequest request, StreamObserver<AddOrganizationMembershipResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var body = requests.valid(new OrganizationController.AddMemberRequest(
                requests.id("user_id", request.getUserId()), OrganizationProto.role(request.getRole())));
        var member = memberships.add(Level.ORGANIZATION, requests.token(), requests.tenant(), id,
                body.userId(), body.role());
        GrpcRequests.reply(observer, AddOrganizationMembershipResponse.newBuilder().setMembership(OrganizationProto.member(member)).build());
    }

    @Override
    public void changeOrganizationMembershipRole(ChangeOrganizationMembershipRoleRequest request, StreamObserver<ChangeOrganizationMembershipRoleResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var membershipId = requests.id("membership_id", request.getMembershipId());
        var body = requests.valid(new OrganizationController.RoleRequest(
                OrganizationProto.role(request.getRole())));
        var member = memberships.changeRole(Level.ORGANIZATION, requests.token(), requests.tenant(), id,
                membershipId, body.role());
        GrpcRequests.reply(observer, ChangeOrganizationMembershipRoleResponse.newBuilder().setMembership(OrganizationProto.member(member)).build());
    }

    @Override
    public void revokeOrganizationMembership(RevokeOrganizationMembershipRequest request, StreamObserver<RevokeOrganizationMembershipResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var membershipId = requests.id("membership_id", request.getMembershipId());
        var member = memberships.revoke(Level.ORGANIZATION, requests.token(), requests.tenant(), id, membershipId);
        GrpcRequests.reply(observer, RevokeOrganizationMembershipResponse.newBuilder().setMembership(OrganizationProto.member(member)).build());
    }

    @Override
    public void listWorkspaces(ListWorkspacesRequest request, StreamObserver<ListWorkspacesResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var page = organizations.workspaces(requests.token(), requests.tenant(), id, paging.page(),
                paging.size());
        var response = ListWorkspacesResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(item -> response.addItems(OrganizationProto.workspace(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void createWorkspace(CreateWorkspaceRequest request, StreamObserver<CreateWorkspaceResponse> observer) {
        var id = requests.id("organization_id", request.getOrganizationId());
        var key = requests.valid(new GrpcRequests.IdempotencyKey(request.getIdempotencyKey()));
        var body = requests.valid(new OrganizationController.NameRequest(request.getName()));
        var result = organizations.createWorkspace(requests.token(), requests.tenant(), id, key.idempotencyKey(),
                body.name());
        GrpcRequests.reply(observer, CreateWorkspaceResponse.newBuilder()
                .setWorkspace(OrganizationProto.workspace(result.unit())).setCreated(result.created()).build());
    }
}
