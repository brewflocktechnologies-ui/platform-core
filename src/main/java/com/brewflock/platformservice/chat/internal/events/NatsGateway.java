package com.brewflock.platformservice.chat.internal.events;

import io.nats.client.Connection;
import io.nats.client.ConnectionListener;
import io.nats.client.Consumer;
import io.nats.client.ConsumerContext;
import io.nats.client.ErrorListener;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.StreamConfiguration;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;

/**
 * The one NATS connection, made when a worker first asks, so that nothing waits for NATS at start-up or in a
 * request. The stream and the consumer are declared again after every reconnect: the server may be a new one.
 */
@Component
public class NatsGateway {

    public static final String STREAM = "CHAT_EVENTS_V1";
    public static final String SUBJECTS = "chat.v1.>";
    public static final String CONSUMER = "chat-realtime";
    // With the retry delay capped at 30 s, about twenty minutes of Centrifugo outage
    static final int MAX_DELIVERIES = 40;

    private static final Logger LOG = LoggerFactory.getLogger(NatsGateway.class);
    private static final int STREAM_NOT_FOUND = 10059;

    private final String url;
    private final String user;
    private final String password;

    private Connection connection;
    private ConsumerContext consumer;
    private volatile boolean stale = true;
    private long retryAt = System.nanoTime();
    private volatile long declareAt = System.nanoTime();

    NatsGateway(@Value("${app.chat.nats.url:}") String url, @Value("${app.chat.nats.user:}") String user,
                @Value("${app.chat.nats.password:}") String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    /** Null while NATS is not configured, not connected, or the stream is not ours to use. */
    synchronized JetStream jetStream() {
        if (!ready()) {
            return null;
        }
        try {
            return connection.jetStream();
        } catch (IOException e) {
            LOG.warn("NATS is not usable: {}", e.toString());
            return null;
        }
    }

    /** The durable consumer of the stream; null as for {@link #jetStream()}. */
    synchronized ConsumerContext consumer() {
        return ready() ? consumer : null;
    }

    /** After a failed call: look at the stream and the consumer again before the next one. */
    void redeclare() {
        stale = true;
        declareAt = System.nanoTime();
    }

    private boolean ready() {
        if (url.isBlank() || !connected()) {
            return false;
        }
        // Not on every tick: a declaration that fails, or a foreign stream, is reported every ten seconds
        if (stale && System.nanoTime() - declareAt >= 0) {
            declareAt = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            try {
                consumer = declare();
                stale = consumer == null;
            } catch (IOException | JetStreamApiException e) {
                LOG.warn("The NATS stream {} could not be declared: {}", STREAM, e.toString());
            }
        }
        return !stale;
    }

    private boolean connected() {
        if (connection == null || connection.getStatus() == Connection.Status.CLOSED) {
            if (System.nanoTime() - retryAt < 0) {
                return false;
            }
            retryAt = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            try {
                connection = Nats.connect(options());
                redeclare();
            } catch (IOException e) {
                LOG.warn("No connection to NATS: {}", e.getMessage());
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return connection.getStatus() == Connection.Status.CONNECTED;
    }

    private Options options() {
        var options = new Options.Builder().server(url).connectionName("platform-core")
                .connectionTimeout(Duration.ofSeconds(2)).maxReconnects(-1).reconnectWait(Duration.ofSeconds(1))
                // A server that stops answering is noticed within half a minute, not the default minutes
                .pingInterval(Duration.ofSeconds(10)).maxPingsOut(2)
                .connectionListener((changed, event) -> {
                    if (event == ConnectionListener.Events.RECONNECTED) {
                        redeclare();
                    }
                    LOG.info("NATS connection: {}", event);
                })
                .errorListener(new ErrorListener() {
                    @Override
                    public void errorOccurred(Connection failed, String error) {
                        LOG.warn("NATS error: {}", error);
                    }

                    @Override
                    public void slowConsumerDetected(Connection slow, Consumer behind) {
                        LOG.warn("NATS consumer is slow");
                    }
                });
        if (!user.isBlank()) {
            options.userInfo(user, password);
        }
        return options.build();
    }

    // Null when a stream of this name holds something else: it is somebody's data, so it is left alone
    private ConsumerContext declare() throws IOException, JetStreamApiException {
        JetStreamManagement management = connection.jetStreamManagement();
        try {
            var existing = management.getStreamInfo(STREAM).getConfiguration();
            var subjects = existing.getSubjects();
            if (!subjects.contains(SUBJECTS)) {
                LOG.error("NATS stream {} has subjects {}, not {}: chat events are not published", STREAM,
                        subjects, SUBJECTS);
                return null;
            }
            // Changed limits reach a stream that already exists
            try {
                management.updateStream(limited(StreamConfiguration.builder(existing)));
            } catch (JetStreamApiException refused) {
                // The stream still works with its old limits: publishing must not stop over them
                LOG.warn("The limits of the NATS stream {} could not be changed: {}", STREAM, refused.getMessage());
            }
        } catch (JetStreamApiException e) {
            if (e.getApiErrorCode() != STREAM_NOT_FOUND) {
                throw e;
            }
            management.addStream(limited(StreamConfiguration.builder().name(STREAM).subjects(SUBJECTS)));
        }
        management.addOrUpdateConsumer(STREAM, ConsumerConfiguration.builder().durable(CONSUMER)
                .ackPolicy(AckPolicy.Explicit).ackWait(Duration.ofSeconds(30)).maxDeliver(MAX_DELIVERIES).build());
        return connection.getStreamContext(STREAM).getConsumerContext(CONSUMER);
    }

    private static StreamConfiguration limited(StreamConfiguration.Builder stream) {
        return stream.maxAge(Duration.ofDays(7)).maxBytes(512L * 1024 * 1024)
                .duplicateWindow(Duration.ofMinutes(2)).build();
    }

    @PreDestroy
    synchronized void close() throws InterruptedException {
        if (connection != null) {
            connection.close();
        }
    }
}
