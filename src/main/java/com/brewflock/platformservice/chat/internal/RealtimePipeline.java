package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.tenant.TenantSession;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.Kind;
import io.micrometer.observation.transport.ReceiverContext;
import io.micrometer.observation.transport.SenderContext;
import io.nats.client.Connection;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.Message;
import io.nats.client.MessageConsumer;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.PublishOptions;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.StorageType;
import io.nats.client.api.StreamConfiguration;
import io.nats.client.impl.Headers;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Outbox to JetStream to Centrifugo. Delivery is at least once: the outbox row is marked published
 * only after JetStream acknowledges it, and the JetStream message is acknowledged only after
 * Centrifugo accepts it. Duplicates are dropped by message id, checkpoint and idempotency key.
 * While NATS or Centrifugo is down, chat commands keep working and events wait.
 */
@Component
class RealtimePipeline {
    static final String STREAM = "CHAT_EVENTS";
    static final String CONSUMER = "chat-realtime";
    private static final Logger log = LoggerFactory.getLogger(RealtimePipeline.class);
    private static final int BATCH = 50;
    private static final int MAX_DELIVERIES = 50;
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final ChatProperties properties;
    private final ChatStore store;
    private final TenantSession tenantSession;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final RestClient centrifugo;
    private final ObservationRegistry observations;

    private final AtomicBoolean relaying = new AtomicBoolean();
    private Connection nats;
    private MessageConsumer consumption;
    private boolean unavailable;

    RealtimePipeline(ChatProperties properties, ChatStore store, TenantSession tenantSession, ObjectMapper json,
                     PlatformTransactionManager transactionManager, ObservationRegistry observations) {
        this.observations = observations;
        this.properties = properties;
        this.store = store;
        this.tenantSession = tenantSession;
        this.json = json;
        this.tx = new TransactionTemplate(transactionManager);
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT)
                .version(HttpClient.Version.HTTP_1_1).build());
        requests.setReadTimeout(TIMEOUT);
        this.centrifugo = RestClient.builder().requestFactory(requests).observationRegistry(observations).build();
    }

    // Fixed rate runs on its own thread, so a slow or absent NATS never holds up routing
    @Scheduled(fixedRateString = "${app.chat.relay-delay-ms:500}")
    void relayPending() {
        if (!properties.realtimeEnabled() || !relaying.compareAndSet(false, true)) {
            return;
        }
        try {
            if (!connected()) {
                if (!unavailable) {
                    log.warn("NATS is not available; chat events are waiting in the outbox");
                    unavailable = true;
                }
                return;
            }
            if (unavailable) {
                log.info("NATS is available again");
                unavailable = false;
            }
            for (UUID tenant : store.activeTenants()) {
                try {
                    relay(tenant);
                } catch (RuntimeException e) {
                    log.warn("Outbox relay failed for tenant {}", tenant, e);
                }
            }
        } finally {
            relaying.set(false);
        }
    }

    /** Publishes one batch of a tenant's due outbox rows. Rows another instance holds are skipped. */
    private void relay(UUID tenant) {
        tx.executeWithoutResult(status -> {
            tenantSession.apply(tenant);
            for (ChatStore.OutboxRow row : store.lockPendingOutbox(tenant, BATCH)) {
                try {
                    String subject = "chat.events." + tenant + "." + row.eventType().substring("chat.".length());
                    send(subject, row);
                    store.markPublished(tenant, row.id());
                } catch (IOException | JetStreamApiException | RuntimeException e) {
                    long delay = Math.min(60, 1L << Math.min(row.attempts(), 6));
                    log.warn("Could not publish event {} (attempt {}), retrying in {} s: {}",
                            row.id(), row.attempts() + 1, delay, e.toString());
                    store.markPublishFailed(tenant, row.id(), Instant.now().plusSeconds(delay));
                    // The stream may be gone (NATS data lost): declare it again on the next pass
                    stopConsuming();
                    break;
                }
            }
        });
    }

    /** Publishes one outbox row, continuing the trace of the request that wrote it. */
    private void send(String subject, ChatStore.OutboxRow row) throws IOException, JetStreamApiException {
        var stored = new ReceiverContext<JsonNode>(
                (carrier, key) -> carrier.path(key).asString(null), Kind.CONSUMER);
        stored.setCarrier(json.readTree(row.payload()));
        Observation relay = Observation.createNotStarted("chat.event.relay", () -> stored, observations)
                .lowCardinalityKeyValue("type", row.eventType());
        relay.start();
        try (Observation.Scope _ = relay.openScope()) {
            var headers = new Headers();
            var outgoing = new SenderContext<Headers>(
                    (carrier, key, value) -> carrier.put(key, value), Kind.PRODUCER);
            outgoing.setCarrier(headers);
            Observation publish = Observation.createNotStarted("chat.event.publish", () -> outgoing, observations)
                    .lowCardinalityKeyValue("type", row.eventType())
                    .start();
            try {
                nats.jetStream().publish(subject, headers, row.payload().getBytes(StandardCharsets.UTF_8),
                        PublishOptions.builder().messageId(row.id().toString()).streamTimeout(TIMEOUT).build());
            } catch (IOException | JetStreamApiException | RuntimeException e) {
                publish.error(e);
                throw e;
            } finally {
                publish.stop();
            }
        } finally {
            relay.stop();
        }
    }

    /** Connects, declares the stream and durable consumer and starts consuming. jnats reconnects by itself. */
    private synchronized boolean connected() {
        try {
            if (nats == null) {
                nats = Nats.connect(new Options.Builder().server(properties.natsUrl()).maxReconnects(-1)
                        .connectionTimeout(TIMEOUT).build());
            }
            if (nats.getStatus() != Connection.Status.CONNECTED) {
                return false;
            }
            if (consumption == null) {
                declareStream(nats.jetStreamManagement());
                consumption = nats.getStreamContext(STREAM).getConsumerContext(CONSUMER).consume(this::deliver);
            }
            return true;
        } catch (IOException | JetStreamApiException e) {
            // The cause once per outage; after that relayPending's single warning stands
            if (unavailable) {
                log.debug("NATS is not available: {}", e.toString());
            } else {
                log.warn("NATS is not available: {}", e.toString());
            }
            return false;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private synchronized void stopConsuming() {
        if (consumption != null) {
            consumption.stop();
            consumption = null;
        }
    }

    private static void declareStream(JetStreamManagement management) throws IOException, JetStreamApiException {
        StreamConfiguration stream = StreamConfiguration.builder().name(STREAM).subjects("chat.events.>")
                .storageType(StorageType.File).maxAge(Duration.ofDays(1)).build();
        if (management.getStreamNames().contains(STREAM)) {
            management.updateStream(stream);
        } else {
            management.addStream(stream);
        }
        management.addOrUpdateConsumer(STREAM, ConsumerConfiguration.builder().durable(CONSUMER)
                .ackPolicy(AckPolicy.Explicit).ackWait(Duration.ofSeconds(30)).maxDeliver(MAX_DELIVERIES).build());
    }

    private void deliver(Message message) {
        var incoming = new ReceiverContext<Message>(
                (carrier, key) -> carrier.hasHeaders() ? carrier.getHeaders().getFirst(key) : null, Kind.CONSUMER);
        incoming.setCarrier(message);
        Observation.createNotStarted("chat.event.deliver", () -> incoming, observations)
                .observe(() -> forward(message));
    }

    private void forward(Message message) {
        UUID tenant;
        UUID eventId;
        ObjectNode event;
        List<String> channels;
        try {
            event = (ObjectNode) json.readTree(message.getData());
            tenant = UUID.fromString(event.get("tenantId").asString());
            eventId = UUID.fromString(event.get("eventId").asString());
            channels = event.remove("channels").valueStream().map(JsonNode::asString).toList();
            event.remove(List.of("traceparent", "tracestate"));
        } catch (RuntimeException e) {
            log.error("Discarding malformed event on {}: {}", message.getSubject(), e.toString());
            message.term();
            return;
        }
        try {
            boolean done = tx.execute(status -> {
                tenantSession.apply(tenant);
                return store.isProcessed(tenant, CONSUMER, eventId);
            });
            if (!done) {
                publish(eventId, channels, event);
                tx.executeWithoutResult(status -> {
                    tenantSession.apply(tenant);
                    store.recordProcessed(tenant, CONSUMER, eventId);
                });
            }
            message.ack();
        } catch (RuntimeException e) {
            long attempt = message.metaData().deliveredCount();
            if (attempt >= MAX_DELIVERIES) {
                log.error("Giving up on event {} of tenant {} after {} deliveries", eventId, tenant, attempt, e);
            } else {
                log.warn("Could not deliver event {} (delivery {}): {}", eventId, attempt, e.toString());
            }
            message.nakWithDelay(Duration.ofSeconds(Math.min(30, attempt * 2)));
        }
    }

    private void publish(UUID eventId, List<String> channels, ObjectNode event) {
        String response = centrifugo.post()
                .uri(properties.centrifugoApiUrl() + "/api/broadcast")
                .header("X-API-Key", properties.centrifugoApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsString(Map.of(
                        "channels", channels, "data", event, "idempotency_key", eventId.toString())))
                .retrieve().body(String.class);
        // Centrifugo reports failures inside a 200 response
        JsonNode result = json.readTree(response);
        JsonNode error = result.findValue("error");
        if (error != null) {
            throw new IllegalStateException("Centrifugo rejected the publication: " + error);
        }
    }

    @PreDestroy
    void close() throws InterruptedException {
        stopConsuming();
        if (nats != null) {
            nats.close();
        }
    }
}
