package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.tenant.TenantSession;
import com.sun.net.httpserver.HttpServer;
import io.nats.client.Connection;
import io.nats.client.ConsumerContext;
import io.nats.client.JetStream;
import io.nats.client.JetStreamManagement;
import io.nats.client.Message;
import io.nats.client.MessageConsumer;
import io.nats.client.MessageHandler;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.PublishOptions;
import io.nats.client.StreamContext;
import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsJetStreamMetaData;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The failure paths of the pipeline, which the integration test cannot provoke on demand. */
class RealtimePipelineTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EVENT = UUID.randomUUID();

    private final ChatStore store = mock(ChatStore.class);
    private final Connection nats = mock(Connection.class);
    private final JetStream jetStream = mock(JetStream.class);
    private final JetStreamManagement management = mock(JetStreamManagement.class);
    private final ConsumerContext consumerContext = mock(ConsumerContext.class);
    private final MessageConsumer consumption = mock(MessageConsumer.class);

    private HttpServer centrifugo;
    private String centrifugoAnswer = "{\"result\":{}}";
    private String broadcast = "";
    private MockedStatic<Nats> natsClient;

    @BeforeEach
    void setUp() throws Exception {
        centrifugo = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        centrifugo.createContext("/api/broadcast", exchange -> {
            broadcast = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] body = centrifugoAnswer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        centrifugo.start();

        StreamContext stream = mock(StreamContext.class);
        when(nats.jetStream()).thenReturn(jetStream);
        when(nats.jetStreamManagement()).thenReturn(management);
        when(nats.getStreamContext(RealtimePipeline.STREAM)).thenReturn(stream);
        when(stream.getConsumerContext(RealtimePipeline.CONSUMER)).thenReturn(consumerContext);
        when(consumerContext.consume(any(MessageHandler.class))).thenReturn(consumption);
        when(nats.getStatus()).thenReturn(Connection.Status.CONNECTED);
        natsClient = mockStatic(Nats.class);
        natsClient.when(() -> Nats.connect(any(Options.class))).thenReturn(nats);
    }

    @AfterEach
    void tearDown() {
        natsClient.close();
        centrifugo.stop(0);
    }

    private RealtimePipeline pipeline(String natsUrl) {
        var properties = new ChatProperties(true, natsUrl, "http://127.0.0.1:" + centrifugo.getAddress().getPort(),
                "key", "secret", "");
        return new RealtimePipeline(properties, store, mock(TenantSession.class), JsonMapper.builder().build(),
                mock(PlatformTransactionManager.class), ObservationRegistry.NOOP);
    }

    private static ChatStore.OutboxRow row(int attempts) {
        return new ChatStore.OutboxRow(EVENT, "chat.message.created", "{}", attempts);
    }

    @Test
    void nothingHappensWithoutANatsUrl() throws Exception {
        RealtimePipeline pipeline = pipeline("");

        pipeline.relayPending();
        pipeline.close();

        verify(store, never()).activeTenants();
        verify(nats, never()).close();
    }

    @Test
    void anOverlappingPassDoesNothing() {
        RealtimePipeline pipeline = pipeline("nats://test");
        when(store.activeTenants()).thenAnswer(invocation -> {
            pipeline.relayPending();
            return List.of();
        });

        pipeline.relayPending();

        verify(store, times(1)).activeTenants();
    }

    @Test
    void eventsWaitWhileNatsIsDownAndFlowWhenItReturns() throws Exception {
        when(nats.getStatus()).thenReturn(Connection.Status.DISCONNECTED, Connection.Status.DISCONNECTED,
                Connection.Status.CONNECTED);
        when(store.activeTenants()).thenReturn(List.of(TENANT));
        when(store.lockPendingOutbox(TENANT, 50)).thenReturn(List.of(row(0)));
        RealtimePipeline pipeline = pipeline("nats://test");

        pipeline.relayPending();
        pipeline.relayPending();
        verify(store, never()).activeTenants();
        pipeline.relayPending();
        pipeline.close();

        verify(management).addStream(any());
        verify(store).markPublished(TENANT, EVENT);
        verify(consumption).stop();
        verify(nats).close();
    }

    @Test
    void aFailedPublicationIsRetriedLaterAndTheStreamDeclaredAgain() throws Exception {
        when(management.getStreamNames()).thenReturn(List.of(RealtimePipeline.STREAM));
        UUID broken = UUID.randomUUID();
        when(store.activeTenants()).thenReturn(List.of(broken, TENANT));
        when(store.lockPendingOutbox(broken, 50)).thenThrow(new IllegalStateException("no database"));
        when(store.lockPendingOutbox(TENANT, 50)).thenReturn(List.of(row(3)));
        when(jetStream.publish(anyString(), any(Headers.class), any(byte[].class), any(PublishOptions.class)))
                .thenThrow(new IOException("gone"));
        RealtimePipeline pipeline = pipeline("nats://test");

        pipeline.relayPending();

        verify(management).updateStream(any());
        verify(store).markPublishFailed(eq(TENANT), eq(EVENT), any());
        verify(consumption).stop();
    }

    @Test
    void aFailingConnectionIsTriedAgainOnTheNextPass() {
        natsClient.when(() -> Nats.connect(any(Options.class)))
                .thenThrow(new IOException("refused"))
                .thenThrow(new InterruptedException());
        RealtimePipeline pipeline = pipeline("nats://test");

        pipeline.relayPending();
        pipeline.relayPending();

        assertThat(Thread.interrupted()).isTrue();
        verify(store, never()).activeTenants();
    }

    private MessageHandler handler() throws Exception {
        pipeline("nats://test").relayPending();
        ArgumentCaptor<MessageHandler> handler = ArgumentCaptor.forClass(MessageHandler.class);
        verify(consumerContext).consume(handler.capture());
        return handler.getValue();
    }

    private static Message event(long deliveries) {
        Message message = mock(Message.class);
        NatsJetStreamMetaData metadata = mock(NatsJetStreamMetaData.class);
        when(metadata.deliveredCount()).thenReturn(deliveries);
        when(message.metaData()).thenReturn(metadata);
        when(message.getData()).thenReturn(("{\"tenantId\":\"" + TENANT + "\",\"eventId\":\"" + EVENT
                + "\",\"channels\":[\"chat:staff\"]}").getBytes(StandardCharsets.UTF_8));
        return message;
    }

    @Test
    void anEventIsDeliveredOnceAndRemembered() throws Exception {
        MessageHandler handler = handler();
        Message first = event(1);
        Message again = event(2);
        when(store.isProcessed(TENANT, RealtimePipeline.CONSUMER, EVENT)).thenReturn(false, true);

        handler.onMessage(first);
        handler.onMessage(again);

        verify(store, times(1)).recordProcessed(TENANT, RealtimePipeline.CONSUMER, EVENT);
        verify(first).ack();
        verify(again).ack();
    }

    @Test
    void aRejectedPublicationIsAskedForAgain() throws Exception {
        MessageHandler handler = handler();
        centrifugoAnswer = "{\"result\":{\"responses\":[{\"error\":{\"code\":100}}]}}";
        Message early = event(1);
        Message last = event(50);

        handler.onMessage(early);
        handler.onMessage(last);

        verify(early).nakWithDelay(Duration.ofSeconds(2));
        verify(last).nakWithDelay(Duration.ofSeconds(30));
        verify(early, never()).ack();
    }

    // The trace context is for the services, not for browsers
    @Test
    void theTraceContextIsNotSentToBrowsers() throws Exception {
        MessageHandler handler = handler();
        Message message = event(1);
        when(message.getData()).thenReturn(("{\"tenantId\":\"" + TENANT + "\",\"eventId\":\"" + EVENT
                + "\",\"channels\":[\"chat:staff\"],\"traceparent\":\"00-abc-def-01\"}")
                .getBytes(StandardCharsets.UTF_8));

        handler.onMessage(message);

        assertThat(broadcast).contains(EVENT.toString()).doesNotContain("traceparent");
    }

    @Test
    void aMalformedEventIsDropped() throws Exception {
        MessageHandler handler = handler();
        Message message = mock(Message.class);
        when(message.getData()).thenReturn("not json".getBytes(StandardCharsets.UTF_8));

        handler.onMessage(message);

        verify(message).term();
    }
}
