package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.chat.internal.events.NatsGateway;
import com.brewflock.platformservice.chat.internal.events.OutboxRelay;
import com.brewflock.platformservice.chat.internal.events.RealtimeConsumer;
import io.nats.client.Connection;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.Nats;
import io.nats.client.Options;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.io.IOException;
import java.time.Duration;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Chat with a real NATS and a real Centrifugo, at platform-infra's versions, each behind a proxy that a test
 * can cut. The workers are off: a test ticks the relay and the consumer itself.
 */
abstract class ChatEventsIT extends ChatAgentIT {

    static final String SECRET = "it-token-secret-of-at-least-32-bytes";

    static final GenericContainer<?> NATS = new GenericContainer<>("nats:2.15.3-alpine")
            .withCommand("-js", "--user", "platform", "--pass", "it-nats-password")
            .withExposedPorts(4222)
            .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
    static final GenericContainer<?> CENTRIFUGO = new GenericContainer<>("centrifugo/centrifugo:v6.10.5")
            .withEnv("CENTRIFUGO_HTTP_API_KEY", "it-api-key")
            .withEnv("CENTRIFUGO_CLIENT_TOKEN_HMAC_SECRET_KEY", SECRET)
            .withEnv("CENTRIFUGO_CLIENT_ALLOWED_ORIGINS", SHOP)
            // As platform-infra's centrifugo/config.json: one namespace, with every permission off
            .withEnv("CENTRIFUGO_CHANNEL_NAMESPACES", "[{\"name\":\"chat\"}]")
            .withEnv("CENTRIFUGO_HEALTH_ENABLED", "true")
            .withExposedPorts(8000)
            .waitingFor(Wait.forHttp("/health").forPort(8000));

    static {
        NATS.start();
        CENTRIFUGO.start();
    }

    static final TcpProxy NATS_PROXY = new TcpProxy(NATS.getHost(), NATS.getMappedPort(4222));
    static final TcpProxy CENTRIFUGO_PROXY = new TcpProxy(CENTRIFUGO.getHost(), CENTRIFUGO.getMappedPort(8000));

    private static Connection direct;

    @Autowired
    OutboxRelay relay;
    @Autowired
    RealtimeConsumer consumer;

    @DynamicPropertySource
    static void servers(DynamicPropertyRegistry registry) {
        registry.add("app.chat.nats.url", () -> "nats://localhost:" + NATS_PROXY.port());
        registry.add("app.chat.nats.user", () -> "platform");
        registry.add("app.chat.nats.password", () -> "it-nats-password");
        registry.add("app.chat.centrifugo.api-url", () -> "http://localhost:" + CENTRIFUGO_PROXY.port());
        registry.add("app.chat.centrifugo.api-key", () -> "it-api-key");
        registry.add("app.chat.centrifugo.token-secret", () -> SECRET);
        registry.add("app.chat.centrifugo.public-url", ChatEventsIT::websocket);
    }

    static String websocket() {
        return "ws://" + CENTRIFUGO.getHost() + ":" + CENTRIFUGO.getMappedPort(8000) + "/connection/websocket";
    }

    @BeforeEach
    void serversUpAndTheStreamEmpty() throws IOException, JetStreamApiException {
        NATS_PROXY.up();
        CENTRIFUGO_PROXY.up();
        try {
            jetStream().purgeStream(NatsGateway.STREAM);
        } catch (JetStreamApiException e) {
            assertThat(e.getErrorCode()).isEqualTo(404);
        }
    }

    /** NATS as the test sees it, not through the proxy. */
    static synchronized JetStreamManagement jetStream() throws IOException {
        if (direct == null) {
            try {
                direct = Nats.connect(new Options.Builder()
                        .server("nats://" + NATS.getHost() + ":" + NATS.getMappedPort(4222))
                        .userInfo("platform", "it-nats-password").build());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        return direct.jetStreamManagement();
    }

    /** Ticks until the condition holds: a connection or a redelivery may take a few seconds. */
    static void until(Runnable tick, BooleanSupplier done) {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!done.getAsBoolean()) {
            assertThat(System.nanoTime()).as("done within 30 s").isLessThan(deadline);
            tick.run();
            pause(100);
        }
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    long outbox(String status) {
        return count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid AND status = ?",
                tenant, status);
    }

    /** As if the worker had something to do now. */
    void due() {
        admin.update("UPDATE platform.chat_pending_work SET due_at = now() WHERE tenant_id = ?::uuid "
                + "AND kind = 'OUTBOX'", tenant);
    }

    /** Relays this tenant's events, connecting first if need be. */
    void relayAll() {
        until(() -> {
            due();
            relay.tick();
        }, () -> outbox("PENDING") + outbox("PROCESSING") == 0);
    }
}
