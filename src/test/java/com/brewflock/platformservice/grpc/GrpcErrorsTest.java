package com.brewflock.platformservice.grpc;

import com.brewflock.platformservice.problem.DomainException;
import com.google.rpc.ErrorInfo;
import io.grpc.Status;
import io.grpc.protobuf.StatusProto;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;

class GrpcErrorsTest {

    private final GrpcErrors errors = new GrpcErrors();

    @Test
    void anUnexpectedFailureSaysNothingAboutItself() {
        var answer = errors.handleException(new IllegalStateException("SELECT secret FROM somewhere"));

        assertThat(answer.getStatus().getCode()).isEqualTo(Status.Code.INTERNAL);
        assertThat(answer.getStatus().getDescription()).isEqualTo("Unexpected error");
    }

    @Test
    void aProblemCodeTravelsAsTheReason() throws Exception {
        var answer = errors.handleException(
                new DomainException(DomainException.Kind.RATE_LIMITED, "CHAT_SITE_BUSY", "Busy"));

        assertThat(answer.getStatus().getCode()).isEqualTo(Status.Code.RESOURCE_EXHAUSTED);
        var details = StatusProto.fromThrowable(answer).getDetails(0);
        assertThat(details.unpack(ErrorInfo.class).getReason()).isEqualTo("CHAT_SITE_BUSY");
    }

    @Test
    void theKindTravelsSoThatConflictAndUnprocessableDiffer() throws Exception {
        for (var kind : DomainException.Kind.values()) {
            var answer = errors.handleException(new DomainException(kind, "No"));

            var info = StatusProto.fromThrowable(answer).getDetails(0).unpack(ErrorInfo.class);
            assertThat(info.getMetadataMap()).containsEntry("kind", kind.name());
            assertThat(info.getReason()).isEqualTo(kind.name());
        }
    }

    @Test
    void securityRefusalsAreLeftToSpringSecurity() {
        assertThat(errors.handleException(new AccessDeniedException("no"))).isNull();
    }
}
