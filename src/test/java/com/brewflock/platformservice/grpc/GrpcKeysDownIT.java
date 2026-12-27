package com.brewflock.platformservice.grpc;

import com.brewflock.platformservice.TestIssuer;
import com.brewflock.contracts.identity.v1.GetMeRequest;
import com.brewflock.contracts.identity.v1.IdentityServiceGrpc;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.Test;
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Keycloak's keys cannot be fetched: that is our failure, not a bad token, so the caller must not sign in again. */
@SpringBootTest
class GrpcKeysDownIT {

    @LocalGrpcServerPort
    private int grpcPort;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
        // Cached contexts stay alive: their workers would take the chat tests' work on the shared database
        registry.add("app.chat.workers-enabled", () -> "false");
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> "http://127.0.0.1:1/certs");
    }

    @Test
    void answersUnavailable() {
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpcPort).usePlaintext().build();
        try {
            var headers = new Metadata();
            headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER),
                    "Bearer " + TestIssuer.token("keys-down"));
            var stub = IdentityServiceGrpc.newBlockingStub(channel)
                    .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));

            assertThatThrownBy(() -> stub.getMe(GetMeRequest.getDefaultInstance()))
                    .isInstanceOfSatisfying(StatusRuntimeException.class, e ->
                            org.assertj.core.api.Assertions.assertThat(e.getStatus().getCode())
                                    .isEqualTo(Status.Code.UNAVAILABLE));
        } finally {
            channel.shutdownNow();
        }
    }
}
