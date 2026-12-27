package com.brewflock.platformservice.grpc;

import com.brewflock.platformservice.problem.DomainException;
import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.grpc.server.exception.GrpcExceptionHandler;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;

/**
 * The gRPC twin of the REST problem details. Every refusal carries an ErrorInfo: the problem's {@code code}, or
 * else its kind, as the reason, and the kind in the metadata (CONFLICT and UNPROCESSABLE share a status).
 */
@Component
class GrpcErrors implements GrpcExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GrpcErrors.class);

    @Override
    public StatusException handleException(Throwable failure) {
        return switch (failure) {
            case DomainException e -> refusal(e);
            case DuplicateKeyException _ -> Status.ALREADY_EXISTS.withDescription("It already exists").asException();
            case PessimisticLockingFailureException _ ->
                    Status.ABORTED.withDescription("Changed by someone else: try again").asException();
            // The signing keys could not be fetched: REST answers 500. UNAUTHENTICATED would ask for a new sign-in
            case AuthenticationServiceException _ -> {
                log.error("Could not check an access token", failure);
                yield Status.UNAVAILABLE.withDescription("Sign-in cannot be checked: try again").asException();
            }
            // Spring Security's own handler answers these; a status is already one
            case AuthenticationException _, AccessDeniedException _, StatusRuntimeException _ -> null;
            case StatusException e -> e;
            default -> {
                log.error("Unhandled failure of a gRPC call", failure);
                yield Status.INTERNAL.withDescription("Unexpected error").asException();
            }
        };
    }

    private static StatusException refusal(DomainException e) {
        Status status = switch (e.kind()) {
            case NOT_FOUND -> Status.NOT_FOUND;
            case CONFLICT, UNPROCESSABLE -> Status.FAILED_PRECONDITION;
            case DENIED -> Status.PERMISSION_DENIED;
            case UNAUTHENTICATED -> Status.UNAUTHENTICATED;
            case TOO_LARGE, RATE_LIMITED -> Status.RESOURCE_EXHAUSTED;
            case UNAVAILABLE -> Status.UNAVAILABLE;
        };
        var answer = com.google.rpc.Status.newBuilder()
                .setCode(status.getCode().value())
                .setMessage(e.getMessage());
        answer.addDetails(Any.pack(ErrorInfo.newBuilder()
                .setReason(e.code() != null ? e.code() : e.kind().name())
                .setDomain("platform-core")
                .putMetadata("kind", e.kind().name())
                .build()));
        return StatusProto.toStatusException(answer.build());
    }
}
