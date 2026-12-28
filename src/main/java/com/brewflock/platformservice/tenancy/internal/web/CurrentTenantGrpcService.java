package com.brewflock.platformservice.tenancy.internal.web;

import com.brewflock.contracts.tenancy.v1.AddMembershipRequest;
import com.brewflock.contracts.tenancy.v1.AddMembershipResponse;
import com.brewflock.contracts.tenancy.v1.ChangeMembershipRoleRequest;
import com.brewflock.contracts.tenancy.v1.ChangeMembershipRoleResponse;
import com.brewflock.contracts.tenancy.v1.GetCurrentTenantRequest;
import com.brewflock.contracts.tenancy.v1.GetCurrentTenantResponse;
import com.brewflock.contracts.tenancy.v1.ListMembershipsRequest;
import com.brewflock.contracts.tenancy.v1.ListMembershipsResponse;
import com.brewflock.contracts.tenancy.v1.LookupUserRequest;
import com.brewflock.contracts.tenancy.v1.LookupUserResponse;
import com.brewflock.contracts.tenancy.v1.RenameCurrentTenantRequest;
import com.brewflock.contracts.tenancy.v1.RenameCurrentTenantResponse;
import com.brewflock.contracts.tenancy.v1.RevokeMembershipRequest;
import com.brewflock.contracts.tenancy.v1.RevokeMembershipResponse;
import com.brewflock.contracts.tenancy.v1.CurrentTenantServiceGrpc;
import com.brewflock.contracts.tenancy.v1.User;
import com.brewflock.platformservice.grpc.GrpcRequests;
import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.internal.TenantMembers;
import io.grpc.stub.StreamObserver;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/** {@link CurrentTenantController} over gRPC, with the same constraints. */
@Service
// The native binary checks nothing on a validated record it has no hint for
@RegisterReflectionForBinding({CurrentTenantGrpcService.Email.class, CurrentTenantController.RenameRequest.class,
        CurrentTenantController.AddMembershipRequest.class, CurrentTenantController.ChangeRoleRequest.class})
class CurrentTenantGrpcService extends CurrentTenantServiceGrpc.CurrentTenantServiceImplBase {

    record Email(@NotBlank @Size(max = 254) String email) {
    }

    private final TenantMembers members;
    private final GrpcRequests requests;

    CurrentTenantGrpcService(TenantMembers members, GrpcRequests requests) {
        this.members = members;
        this.requests = requests;
    }

    @Override
    public void getCurrentTenant(GetCurrentTenantRequest request, StreamObserver<GetCurrentTenantResponse> observer) {
        GrpcRequests.reply(observer, GetCurrentTenantResponse.newBuilder()
                .setTenant(TenancyProto.tenant(members.current(requests.token(), requests.tenant()))).build());
    }

    @Override
    public void renameCurrentTenant(RenameCurrentTenantRequest request, StreamObserver<RenameCurrentTenantResponse> observer) {
        var body = requests.valid(new CurrentTenantController.RenameRequest(request.getName()));
        var tenant = members.rename(requests.token(), requests.tenant(), body.name());
        GrpcRequests.reply(observer, RenameCurrentTenantResponse.newBuilder().setTenant(TenancyProto.tenant(tenant)).build());
    }

    @Override
    public void listMemberships(ListMembershipsRequest request, StreamObserver<ListMembershipsResponse> observer) {
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var page = members.list(requests.token(), requests.tenant(), paging.page(), paging.size());
        var response = ListMembershipsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(listed -> {
            var m = listed.membership();
            response.addItems(TenancyProto.membership(m.id(), m.userId(), listed.displayName(), listed.email(),
                    m.role(), m.status(), m.createdAt(), m.revokedAt()));
        });
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void lookupUser(LookupUserRequest request, StreamObserver<LookupUserResponse> observer) {
        var wanted = requests.valid(new Email(request.getEmail()));
        var person = members.lookup(requests.token(), requests.tenant(), wanted.email())
                .orElseThrow(() -> new DomainException(DomainException.Kind.NOT_FOUND, "No such user"));
        var user = User.newBuilder().setId(person.id().toString());
        if (person.displayName() != null) {
            user.setDisplayName(person.displayName());
        }
        if (person.email() != null) {
            user.setEmail(person.email());
        }
        GrpcRequests.reply(observer, LookupUserResponse.newBuilder().setUser(user).build());
    }

    @Override
    public void addMembership(AddMembershipRequest request, StreamObserver<AddMembershipResponse> observer) {
        var body = requests.valid(new CurrentTenantController.AddMembershipRequest(
                requests.id("user_id", request.getUserId()), TenancyProto.role(request.getRole())));
        var membership = members.add(requests.token(), requests.tenant(), body.userId(), body.role());
        GrpcRequests.reply(observer, AddMembershipResponse.newBuilder().setMembership(TenancyProto.membership(membership)).build());
    }

    @Override
    public void changeMembershipRole(ChangeMembershipRoleRequest request, StreamObserver<ChangeMembershipRoleResponse> observer) {
        var id = requests.id("membership_id", request.getMembershipId());
        var body = requests.valid(new CurrentTenantController.ChangeRoleRequest(
                TenancyProto.role(request.getRole())));
        var membership = members.changeRole(requests.token(), requests.tenant(), id, body.role());
        GrpcRequests.reply(observer, ChangeMembershipRoleResponse.newBuilder().setMembership(TenancyProto.membership(membership)).build());
    }

    @Override
    public void revokeMembership(RevokeMembershipRequest request, StreamObserver<RevokeMembershipResponse> observer) {
        var membership = members.revoke(requests.token(), requests.tenant(),
                requests.id("membership_id", request.getMembershipId()));
        GrpcRequests.reply(observer, RevokeMembershipResponse.newBuilder().setMembership(TenancyProto.membership(membership)).build());
    }
}
