package com.brewflock.platformservice.tenancy.internal.grpc;

import com.brewflock.contracts.tenancy.v1.ListMyTenantsRequest;
import com.brewflock.contracts.tenancy.v1.ListMyTenantsResponse;
import com.brewflock.contracts.tenancy.v1.MyTenant;
import com.brewflock.contracts.tenancy.v1.TenancyServiceGrpc;
import com.brewflock.contracts.tenancy.v1.TenantRole;
import com.brewflock.contracts.tenancy.v1.TenantStatus;
import com.brewflock.platformservice.grpc.GrpcRequests;
import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.tenancy.internal.OwnTenants;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

/** MyTenantsController over gRPC. */
@Service
class TenancyGrpcService extends TenancyServiceGrpc.TenancyServiceImplBase {

    private final OwnTenants tenants;
    private final IdentityFacade identity;
    private final GrpcRequests requests;

    TenancyGrpcService(OwnTenants tenants, IdentityFacade identity, GrpcRequests requests) {
        this.tenants = tenants;
        this.identity = identity;
        this.requests = requests;
    }

    @Override
    public void listMyTenants(ListMyTenantsRequest request, StreamObserver<ListMyTenantsResponse> observer) {
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var page = tenants.of(identity.resolve(requests.token()).userId(), paging.page(), paging.size());
        var response = ListMyTenantsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(item -> response.addItems(MyTenant.newBuilder()
                .setTenantId(item.tenantId().toString())
                .setTenantKey(item.tenantKey())
                .setName(item.name())
                .setStatus(TenantStatus.valueOf("TENANT_STATUS_" + item.status().name()))
                .setRole(TenantRole.valueOf("TENANT_ROLE_" + item.role().name()))));
        GrpcRequests.reply(observer, response.build());
    }
}
