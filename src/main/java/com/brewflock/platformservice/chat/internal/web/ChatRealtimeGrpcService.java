package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.contracts.chat.v1.ChatRealtimeServiceGrpc;
import com.brewflock.contracts.chat.v1.CreateRealtimeTokenRequest;
import com.brewflock.contracts.chat.v1.CreateRealtimeTokenResponse;
import com.brewflock.platformservice.chat.internal.realtime.RealtimeTokens;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

/** RealtimeController over gRPC, with the same constraints. */
@Service
class ChatRealtimeGrpcService extends ChatRealtimeServiceGrpc.ChatRealtimeServiceImplBase {

    private final RealtimeTokens tokens;
    private final GrpcRequests requests;

    ChatRealtimeGrpcService(RealtimeTokens tokens, GrpcRequests requests) {
        this.tokens = tokens;
        this.requests = requests;
    }

    @Override
    public void createRealtimeToken(CreateRealtimeTokenRequest request, StreamObserver<CreateRealtimeTokenResponse> observer) {
        var token = tokens.agent(requests.token(), requests.tenant());
        var response = CreateRealtimeTokenResponse.newBuilder()
                .setToken(token.token())
                .setExpiresAt(GrpcRequests.timestamp(token.expiresAt()))
                .addAllChannels(token.channels());
        if (token.endpoint() != null) {
            response.setEndpoint(token.endpoint());
        }
        GrpcRequests.reply(observer, response.build());
    }
}
