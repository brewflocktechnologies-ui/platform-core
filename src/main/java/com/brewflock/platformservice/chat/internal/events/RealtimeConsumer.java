package com.brewflock.platformservice.chat.internal.events;

import com.brewflock.platformservice.chat.internal.realtime.Centrifugo;
import com.brewflock.platformservice.chat.internal.realtime.RealtimeRouting;
import io.nats.client.ConsumerContext;
import io.nats.client.FetchConsumeOptions;
import io.nats.client.FetchConsumer;
import io.nats.client.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

/**
 * Takes events from JetStream and tells the browsers, through Centrifugo. It needs no database: the events
 * carry the routing ids. An event is acknowledged only when Centrifugo took it; after ten deliveries it is
 * given up, and clients catch up over REST.
 */
@Component
public class RealtimeConsumer {

    private static final Logger LOG = LoggerFactory.getLogger(RealtimeConsumer.class);
    private static final FetchConsumeOptions FETCH =
            FetchConsumeOptions.builder().maxMessages(50).expiresIn(1000).build();

    private final NatsGateway nats;
    private final Centrifugo centrifugo;
    private final JsonMapper json;

    RealtimeConsumer(NatsGateway nats, Centrifugo centrifugo, JsonMapper json) {
        this.nats = nats;
        this.centrifugo = centrifugo;
        this.json = json;
    }

    public void tick() {
        if (!centrifugo.configured()) {
            return;
        }
        ConsumerContext consumer = nats.consumer();
        if (consumer == null) {
            return;
        }
        try (FetchConsumer fetch = consumer.fetch(FETCH)) {
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            boolean reachable = true;
            for (Message message = fetch.nextMessage(); message != null; message = fetch.nextMessage()) {
                if (reachable && System.nanoTime() - until < 0) {
                    reachable = forward(message);
                } else {
                    retry(message);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            LOG.warn("Chat events could not be fetched: {}", e.toString());
            nats.redeclare();
        }
    }

    // False when Centrifugo did not answer: the rest of the batch is not worth trying
    private boolean forward(Message message) {
        try {
            JsonNode event = json.readTree(message.getData());
            if (centrifugo.publish(event.path("eventId").asString(), RealtimeRouting.route(event))) {
                message.ack();
            } else {
                retry(message);
            }
            return true;
        } catch (JacksonException | IllegalArgumentException e) {
            LOG.error("A message on {} is no chat event: dropped", message.getSubject(), e);
            message.term();
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Centrifugo did not take a chat event: {}", e.getMessage());
            retry(message);
            return false;
        }
    }

    private static void retry(Message message) {
        long delivered = message.metaData().deliveredCount();
        if (delivered >= 10) {
            LOG.warn("A chat notification is given up after {} deliveries", delivered);
        }
        message.nakWithDelay(Duration.ofSeconds(Math.min(1L << Math.min(delivered, 5), 30)));
    }
}
