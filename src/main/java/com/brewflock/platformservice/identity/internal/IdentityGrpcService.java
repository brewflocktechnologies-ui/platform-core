package com.brewflock.platformservice.identity.internal;

import com.brewflock.contracts.identity.v1.GetMeRequest;
import com.brewflock.contracts.identity.v1.GetMeResponse;
import com.brewflock.contracts.identity.v1.IdentityServiceGrpc;
import com.brewflock.platformservice.grpc.GrpcRequests;
import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.identity.IdentityPrincipal;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

/** {@link MeController} over gRPC. */
@Service
class IdentityGrpcService extends IdentityServiceGrpc.IdentityServiceImplBase {

    private final IdentityFacade identity;
    private final GrpcRequests requests;

    IdentityGrpcService(IdentityFacade identity, GrpcRequests requests) {
        this.identity = identity;
        this.requests = requests;
    }

    @Override
    public void getMe(GetMeRequest request, StreamObserver<GetMeResponse> observer) {
        IdentityPrincipal me = identity.resolve(requests.token());
        var response = GetMeResponse.newBuilder().setUserId(me.userId().toString()).setStatus(me.status());
        if (me.displayName() != null) {
            response.setDisplayName(me.displayName());
        }
        if (me.email() != null) {
            response.setEmail(me.email());
        }
        GrpcRequests.reply(observer, response.build());
    }
}
