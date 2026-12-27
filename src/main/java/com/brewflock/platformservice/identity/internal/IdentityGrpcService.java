package com.brewflock.platformservice.identity.internal;

import com.brewflock.contracts.identity.v1.GetMeRequest;
import com.brewflock.contracts.identity.v1.GetMeResponse;
import com.brewflock.contracts.identity.v1.IdentityServiceGrpc;
import com.brewflock.contracts.identity.v1.SearchUsersRequest;
import com.brewflock.contracts.identity.v1.SearchUsersResponse;
import com.brewflock.contracts.identity.v1.UserHit;
import com.brewflock.platformservice.grpc.GrpcRequests;
import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.identity.IdentityPrincipal;
import io.grpc.stub.StreamObserver;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/** {@link MeController} and {@link UserSearchController} over gRPC. */
@Service
@RegisterReflectionForBinding(IdentityGrpcService.Search.class)
class IdentityGrpcService extends IdentityServiceGrpc.IdentityServiceImplBase {

    /** The bounds of the REST q parameter. */
    record Search(@NotBlank @Size(min = 2, max = 100) String q) {
    }

    private final IdentityFacade identity;
    private final UserSearchController users;
    private final GrpcRequests requests;

    IdentityGrpcService(IdentityFacade identity, UserSearchController users, GrpcRequests requests) {
        this.users = users;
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

    // The controller holds the query, so it is the use case here
    @Override
    public void searchUsers(SearchUsersRequest request, StreamObserver<SearchUsersResponse> observer) {
        var search = requests.valid(new Search(request.getQ()));
        var response = SearchUsersResponse.newBuilder();
        users.search(requests.token(), search.q()).items().forEach(hit -> {
            var item = UserHit.newBuilder().setId(hit.id().toString());
            if (hit.displayName() != null) {
                item.setDisplayName(hit.displayName());
            }
            if (hit.email() != null) {
                item.setEmail(hit.email());
            }
            response.addItems(item);
        });
        GrpcRequests.reply(observer, response.build());
    }
}
