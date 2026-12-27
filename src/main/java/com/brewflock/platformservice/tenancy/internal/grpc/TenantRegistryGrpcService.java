package com.brewflock.platformservice.tenancy.internal.grpc;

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
 * TenantAdminController's registry over gRPC. The registry checks no role: GrpcSecurityConfig allows this
 * service to platform administrators only.
 */
@Service
@RegisterReflectionForBinding(TenantRegistryGrpcService.Search.class) // or the native binary checks nothing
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

    private static com.brewflock.platformservice.tenancy.internal.domain.TenantStatus status(TenantStatus status) {
        return switch (status) {
            case TENANT_STATUS_UNSPECIFIED -> null;
            case UNRECOGNIZED -> throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, "status is not known");
            default -> com.brewflock.platformservice.tenancy.internal.domain.TenantStatus
                    .valueOf(status.name().substring("TENANT_STATUS_".length()));
        };
    }
}
