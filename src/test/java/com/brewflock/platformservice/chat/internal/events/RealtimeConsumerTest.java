package com.brewflock.platformservice.chat.internal.events;

import com.brewflock.platformservice.chat.internal.realtime.Centrifugo;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.nats.client.Message;
import io.nats.client.impl.NatsJetStreamMetaData;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RealtimeConsumerTest {

    private static final String EVENT = """
            {"eventId":"e1","eventType":"message.created","tenantId":"00000000-0000-0000-0000-000000000001",
             "data":{"conversationId":"00000000-0000-0000-0000-000000000002"}}""";

    private final Centrifugo centrifugo = mock(Centrifugo.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RealtimeConsumer consumer =
            new RealtimeConsumer(mock(NatsGateway.class), centrifugo, new JsonMapper(), meters);

    @Test
    void aMessageThatIsNoEventIsTerminatedAndCounted() {
        Message message = message("not json", 1);

        consumer.forward(message);

        verify(message).term();
        assertThat(dropped("invalid")).isEqualTo(1);
    }

    @Test
    void theLastDeliveryOfAnEventCentrifugoDoesNotTakeIsCounted() {
        when(centrifugo.publish(any(), any())).thenThrow(new IllegalStateException("down"));

        consumer.forward(message(EVENT, NatsGateway.MAX_DELIVERIES - 1));
        assertThat(dropped("exhausted")).isZero();

        consumer.forward(message(EVENT, NatsGateway.MAX_DELIVERIES));
        assertThat(dropped("exhausted")).isEqualTo(1);
    }

    @Test
    void onlyAFullTraceIdBecomesACorrelationId() {
        assertThat(Outbox.correlationId()).isNull();
        try (var ignored = MDC.putCloseable("traceId", "0af7651916cd43dd8448eb211c80319c")) {
            assertThat(Outbox.correlationId()).isEqualTo("0af7651916cd43dd8448eb211c80319c");
        }
        try (var ignored = MDC.putCloseable("traceId", "0af7651916cd43dd")) {
            assertThat(Outbox.correlationId()).isNull();
        }
    }

    private double dropped(String reason) {
        return meters.counter("chat.realtime.dropped", "reason", reason).count();
    }

    private static Message message(String body, long delivered) {
        Message message = mock(Message.class);
        NatsJetStreamMetaData meta = mock(NatsJetStreamMetaData.class);
        when(meta.deliveredCount()).thenReturn(delivered);
        when(message.metaData()).thenReturn(meta);
        when(message.getData()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        when(message.getSubject()).thenReturn("chat.v1.message.created");
        return message;
    }
}
