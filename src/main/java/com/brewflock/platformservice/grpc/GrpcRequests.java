package com.brewflock.platformservice.grpc;

import com.google.protobuf.Timestamp;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * What a controller gets from Spring MVC, for a gRPC adapter: the token, the tenant, ids and validation. The
 * use cases trust their input, so an adapter validates with the same constraints as its controller.
 */
@Component
@GlobalServerInterceptor
// The native binary checks nothing on a validated record it has no hint for
@RegisterReflectionForBinding({GrpcRequests.Paging.class, GrpcRequests.IdempotencyKey.class})
public class GrpcRequests implements ServerInterceptor {

    private static final Metadata.Key<String> TENANT =
            Metadata.Key.of("x-tenant-id", Metadata.ASCII_STRING_MARSHALLER);
    private static final Context.Key<String> TENANT_VALUE = Context.key("tenant");

    /** The bounds of the REST paging parameters. */
    public record Paging(@Min(0) int page, @Min(1) @Max(100) int size) {
    }

    /** The bounds of the REST Idempotency-Key header. */
    public record IdempotencyKey(@Size(min = 8, max = 128) String idempotencyKey) {
    }

    private final Validator validator;

    GrpcRequests(Validator validator) {
        this.validator = validator;
    }

    @Override
    public <Q, A> ServerCall.Listener<Q> interceptCall(ServerCall<Q, A> call, Metadata headers,
                                                       ServerCallHandler<Q, A> next) {
        return Contexts.interceptCall(Context.current().withValue(TENANT_VALUE, headers.get(TENANT)), call, headers,
                next);
    }

    /** The validated access token of this call. */
    public Jwt token() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt) {
            return jwt.getToken();
        }
        throw refuse(Status.UNAUTHENTICATED, "A valid access token is required");
    }

    /** The tenant the caller selects. The use case verifies their membership. */
    public UUID tenant() {
        String value = TENANT_VALUE.get();
        if (value == null) {
            throw refuse(Status.INVALID_ARGUMENT, "x-tenant-id is required");
        }
        return id("x-tenant-id", value);
    }

    public UUID id(String field, String value) {
        // UUID.fromString also takes shortened groups such as 1-1-1-1-1
        if (value.length() == 36) {
            try {
                return UUID.fromString(value);
            } catch (IllegalArgumentException ignored) {
                // refused below
            }
        }
        throw refuse(Status.INVALID_ARGUMENT, field + " is not a UUID");
    }

    public <T> T valid(T request) {
        var violations = validator.validate(request);
        if (violations.isEmpty()) {
            return request;
        }
        // Field and constraint only: the value is not echoed
        var first = violations.iterator().next();
        throw refuse(Status.INVALID_ARGUMENT, first.getPropertyPath() + " " + first.getMessage());
    }

    public Paging paging(int page, boolean hasSize, int size) {
        return valid(new Paging(page, hasSize ? size : 20));
    }

    public static StatusRuntimeException refuse(Status status, String description) {
        return status.withDescription(description).asRuntimeException();
    }

    public static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }

    public static <T> void reply(StreamObserver<T> observer, T response) {
        observer.onNext(response);
        observer.onCompleted();
    }
}
