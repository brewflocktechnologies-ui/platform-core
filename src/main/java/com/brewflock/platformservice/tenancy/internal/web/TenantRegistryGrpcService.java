package com.brewflock.platformservice.tenancy.internal.web;

import com.brewflock.contracts.tenancy.v1.ActivateTenantRequest;
import com.brewflock.contracts.tenancy.v1.ActivateTenantResponse;
import com.brewflock.contracts.tenancy.v1.CreateTenantRequest;
import com.brewflock.contracts.tenancy.v1.CreateTenantResponse;
import com.brewflock.contracts.tenancy.v1.GetTenantRequest;
import com.brewflock.contracts.tenancy.v1.GetTenantResponse;
import com.brewflock.contracts.tenancy.v1.ListAuditEventsRequest;
import com.brewflock.contracts.tenancy.v1.ListAuditEventsResponse;
import com.brewflock.contracts.tenancy.v1.ListTenantMembershipsRequest;
import com.brewflock.contracts.tenancy.v1.ListTenantMembershipsResponse;
import com.brewflock.contracts.tenancy.v1.RenameTenantRequest;
import com.brewflock.contracts.tenancy.v1.RenameTenantResponse;
import com.brewflock.contracts.tenancy.v1.SuspendTenantRequest;
import com.brewflock.contracts.tenancy.v1.SuspendTenantResponse;
import com.brewflock.contracts.tenancy.v1.AuditEvent;
import com.brewflock.contracts.tenancy.v1.ListTenantsRequest;
import com.brewflock.contracts.tenancy.v1.ListTenantsResponse;
import com.brewflock.contracts.tenancy.v1.TenantRegistryServiceGrpc;
import com.brewflock.contracts.tenancy.v1.TenantStatus;
import com.brewflock.contracts.tenancy.v1.TenantSummary;
import com.brewflock.platformservice.grpc.GrpcRequests;
import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.tenancy.internal.TenantRegistry;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import jakarta.validation.constraints.Size;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/**
 * {@link TenantAdminController} over gRPC. The registry checks no role: GrpcSecurityConfig allows this
 * service to platform administrators only.
 */
@Service
// Or the native binary checks nothing
@RegisterReflectionForBinding({TenantRegistryGrpcService.Search.class,
        TenantAdminController.CreateTenantRequest.class, TenantAdminController.UpdateTenantRequest.class})
class TenantRegistryGrpcService extends TenantRegistryServiceGrpc.TenantRegistryServiceImplBase {

    record Search(@Size(max = 100) String query) {
    }

    private final TenantRegistry registry;
    private final IdentityFacade identity;
    private final GrpcRequests requests;

    TenantRegistryGrpcService(TenantRegistry registry, IdentityFacade identity, GrpcRequests requests) {
        this.registry = registry;
        this.identity = identity;
        this.requests = requests;
    }

    @Override
    public void listTenants(ListTenantsRequest request, StreamObserver<ListTenantsResponse> observer) {
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var search = requests.valid(new Search(request.getQuery()));
        identity.resolve(requests.token());
        var page = registry.list(search.query(), status(request.getStatus()), paging.page(), paging.size());
        var response = ListTenantsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(tenant -> {
            var item = TenantSummary.newBuilder()
                    .setId(tenant.id().toString())
                    .setTenantKey(tenant.tenantKey())
                    .setName(tenant.name())
                    .setStatus(TenantStatus.valueOf("TENANT_STATUS_" + tenant.status().name()))
                    .setCreateTime(GrpcRequests.timestamp(tenant.createdAt()))
                    .setActiveMembers(tenant.activeMembers());
            if (tenant.plan() != null) {
                item.setPlan(tenant.plan());
            }
            response.addItems(item);
        });
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void createTenant(CreateTenantRequest request, StreamObserver<CreateTenantResponse> observer) {
        var key = requests.valid(new GrpcRequests.IdempotencyKey(request.getIdempotencyKey()));
        var body = requests.valid(new TenantAdminController.CreateTenantRequest(request.getTenantKey(),
                request.getName(), requests.id("owner_user_id", request.getOwnerUserId())));
        var result = registry.provision(actor(), key.idempotencyKey(), body.tenantKey(), body.name(),
                body.ownerUserId());
        GrpcRequests.reply(observer, CreateTenantResponse.newBuilder()
                .setTenant(TenancyProto.tenant(result.tenant())).setCreated(result.created()).build());
    }

    @Override
    public void getTenant(GetTenantRequest request, StreamObserver<GetTenantResponse> observer) {
        var id = requests.id("tenant_id", request.getTenantId());
        identity.resolve(requests.token());
        GrpcRequests.reply(observer, GetTenantResponse.newBuilder().setTenant(TenancyProto.tenant(registry.get(id))).build());
    }

    @Override
    public void renameTenant(RenameTenantRequest request, StreamObserver<RenameTenantResponse> observer) {
        var id = requests.id("tenant_id", request.getTenantId());
        var body = requests.valid(new TenantAdminController.UpdateTenantRequest(request.getName()));
        var tenant = registry.rename(actor(), id, body.name());
        GrpcRequests.reply(observer, RenameTenantResponse.newBuilder().setTenant(TenancyProto.tenant(tenant)).build());
    }

    @Override
    public void suspendTenant(SuspendTenantRequest request, StreamObserver<SuspendTenantResponse> observer) {
        var id = requests.id("tenant_id", request.getTenantId());
        GrpcRequests.reply(observer, SuspendTenantResponse.newBuilder().setTenant(TenancyProto.tenant(registry.suspend(actor(), id))).build());
    }

    @Override
    public void activateTenant(ActivateTenantRequest request, StreamObserver<ActivateTenantResponse> observer) {
        var id = requests.id("tenant_id", request.getTenantId());
        GrpcRequests.reply(observer, ActivateTenantResponse.newBuilder().setTenant(TenancyProto.tenant(registry.activate(actor(), id))).build());
    }

    @Override
    public void listTenantMemberships(ListTenantMembershipsRequest request, StreamObserver<ListTenantMembershipsResponse> observer) {
        var id = requests.id("tenant_id", request.getTenantId());
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        identity.resolve(requests.token());
        var page = registry.members(id, paging.page(), paging.size());
        var response = ListTenantMembershipsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(m -> response.addItems(TenancyProto.membership(m.id(), m.userId(), m.displayName(),
                m.email(), m.role(), m.status(), m.createdAt(), null)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void listAuditEvents(ListAuditEventsRequest request, StreamObserver<ListAuditEventsResponse> observer) {
        var id = requests.id("tenant_id", request.getTenantId());
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        identity.resolve(requests.token());
        var page = registry.audit(id, paging.page(), paging.size());
        var response = ListAuditEventsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(entry -> {
            var item = AuditEvent.newBuilder()
                    .setId(entry.id().toString())
                    .setAction(entry.action())
                    .setResourceType(entry.resourceType())
                    .setCreateTime(GrpcRequests.timestamp(entry.createdAt()));
            if (entry.actorUserId() != null) {
                item.setActorUserId(entry.actorUserId().toString());
            }
            if (entry.resourceId() != null) {
                item.setResourceId(entry.resourceId().toString());
            }
            response.addItems(item);
        });
        GrpcRequests.reply(observer, response.build());
    }

    private java.util.UUID actor() {
        return identity.resolve(requests.token()).userId();
    }

    private static com.brewflock.platformservice.tenancy.internal.domain.TenantStatus status(TenantStatus status) {
        return switch (status) {
            case TENANT_STATUS_UNSPECIFIED -> null;
            case UNRECOGNIZED -> throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, "status is not known");
            default -> com.brewflock.platformservice.tenancy.internal.domain.TenantStatus
                    .valueOf(status.name().substring("TENANT_STATUS_".length()));
        };
    }
}
