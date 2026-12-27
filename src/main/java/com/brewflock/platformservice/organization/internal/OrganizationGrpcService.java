package com.brewflock.platformservice.organization.internal;

import com.brewflock.contracts.organization.v1.CreateOrganizationRequest;
import com.brewflock.contracts.organization.v1.CreateOrganizationResponse;
import com.brewflock.contracts.organization.v1.GetOrganizationRequest;
import com.brewflock.contracts.organization.v1.GetOrganizationResponse;
import com.brewflock.contracts.organization.v1.ListOrganizationsRequest;
import com.brewflock.contracts.organization.v1.ListOrganizationsResponse;
import com.brewflock.contracts.organization.v1.Organization;
import com.brewflock.contracts.organization.v1.OrganizationServiceGrpc;
import com.brewflock.contracts.organization.v1.OrganizationStatus;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

/** {@link OrganizationController} over gRPC, with the same constraints. */
@Service
class OrganizationGrpcService extends OrganizationServiceGrpc.OrganizationServiceImplBase {

    private final Organizations organizations;
    private final GrpcRequests requests;

    OrganizationGrpcService(Organizations organizations, GrpcRequests requests) {
        this.organizations = organizations;
        this.requests = requests;
    }

    @Override
    public void listOrganizations(ListOrganizationsRequest request,
                                  StreamObserver<ListOrganizationsResponse> observer) {
        var paging = requests.paging(request.getPage(), request.hasSize(), request.getSize());
        var page = organizations.organizations(requests.token(), requests.tenant(), paging.page(), paging.size());
        var response = ListOrganizationsResponse.newBuilder()
                .setPage(page.page()).setSize(page.size()).setTotal(page.total());
        page.items().forEach(unit -> response.addItems(organization(unit)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void getOrganization(GetOrganizationRequest request, StreamObserver<GetOrganizationResponse> observer) {
        var unit = organizations.organization(requests.token(), requests.tenant(),
                requests.id("organization_id", request.getOrganizationId()));
        GrpcRequests.reply(observer,
                GetOrganizationResponse.newBuilder().setOrganization(organization(unit)).build());
    }

    @Override
    public void createOrganization(CreateOrganizationRequest request,
                                   StreamObserver<CreateOrganizationResponse> observer) {
        var key = requests.valid(new GrpcRequests.IdempotencyKey(request.getIdempotencyKey()));
        var body = requests.valid(new OrganizationController.NameRequest(request.getName()));
        var result = organizations.createOrganization(requests.token(), requests.tenant(), key.idempotencyKey(),
                body.name());
        GrpcRequests.reply(observer, CreateOrganizationResponse.newBuilder()
                .setOrganization(organization(result.unit()))
                .setCreated(result.created())
                .build());
    }

    private static Organization organization(Unit unit) {
        return Organization.newBuilder()
                .setId(unit.id().toString())
                .setName(unit.name())
                .setStatus(OrganizationStatus.valueOf("ORGANIZATION_STATUS_" + unit.status().name()))
                .setCreateTime(GrpcRequests.timestamp(unit.createdAt()))
                .build();
    }
}
