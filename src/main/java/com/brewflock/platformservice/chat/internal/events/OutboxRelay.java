package com.brewflock.platformservice.chat.internal.events;

import com.brewflock.platformservice.chat.internal.ChatScope;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.nats.client.JetStream;
import io.nats.client.PublishOptions;
import io.nats.client.api.PublishAck;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publishes the outbox to JetStream, at least once: claim rows with a lease, publish outside any transaction,
 * then mark what the server acknowledged. A crash in between publishes again when the lease runs out; the
 * event id as {@code Nats-Msg-Id} lets the server drop the copy. A DEAD event is published again only when
 * an operator sets it back to PENDING.
 */
@Component
public class OutboxRelay {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 50;
    private static final int MAX_ATTEMPTS = 30;
    // A tick ends within TICK + ACKS, inside the ten seconds that stopping waits for it
    private static final Duration TICK = Duration.ofSeconds(3);
    private static final Duration ACKS = Duration.ofSeconds(4);

    private record Event(UUID id, UUID eventId, String type, int attempts, String payload) {
    }

    private final ChatScope scope;
    private final Outbox outbox;
    private final NatsGateway nats;
    private final JdbcClient jdbc;
    private final Counter dead;

    OutboxRelay(ChatScope scope, Outbox outbox, NatsGateway nats, JdbcClient jdbc, MeterRegistry meters) {
        this.scope = scope;
        this.outbox = outbox;
        this.nats = nats;
        this.jdbc = jdbc;
        this.dead = meters.counter("chat.outbox.dead");
    }

    public void tick() {
        // Nothing is claimed while NATS is away: an outage costs no attempts
        JetStream stream = nats.jetStream();
        if (stream == null) {
            return;
        }
        long until = System.nanoTime() + TICK.toNanos();
        outbox.forDueTenants("OUTBOX", tenantId -> {
            if (System.nanoTime() - until < 0) {
                relay(stream, tenantId, until);
            }
        });
    }

    private void relay(JetStream stream, UUID tenantId, long until) {
        List<Event> events;
        boolean published;
        do {
            var claim = UUID.randomUUID().toString();
            events = scope.tenant(tenantId, () -> claim(tenantId, claim));
            published = publish(stream, tenantId, claim, events);
        } while (published && events.size() == BATCH && System.nanoTime() - until < 0);
        scope.tenant(tenantId, () -> {
            outbox.rearm(tenantId, "OUTBOX", "SELECT min(CASE status WHEN 'PENDING' THEN next_attempt_at "
                    + "ELSE locked_until END) FROM platform.chat_outbox WHERE tenant_id = :tenant "
                    + "AND status IN ('PENDING', 'PROCESSING')");
            return null;
        });
    }

    private List<Event> claim(UUID tenantId, String claim) {
        return jdbc.sql("""
                        UPDATE platform.chat_outbox SET status = 'PROCESSING', locked_by = :claim,
                            locked_until = now() + interval '30 seconds', attempts = attempts + 1
                        WHERE tenant_id = :tenant AND id IN (SELECT id FROM platform.chat_outbox
                            WHERE tenant_id = :tenant AND (status = 'PENDING' AND next_attempt_at <= now()
                                OR status = 'PROCESSING' AND locked_until < now())
                            ORDER BY next_attempt_at, created_at LIMIT :batch FOR NO KEY UPDATE SKIP LOCKED)
                        RETURNING id, event_id, event_type, attempts, payload::text AS payload
                        """)
                .param("claim", claim).param("tenant", tenantId).param("batch", BATCH)
                .query((rs, i) -> new Event(rs.getObject("id", UUID.class), rs.getObject("event_id", UUID.class),
                        rs.getString("event_type"), rs.getInt("attempts"), rs.getString("payload")))
                .list();
    }

    // False when any publish failed
    private boolean publish(JetStream stream, UUID tenantId, String claim, List<Event> events) {
        var sent = new ArrayList<CompletableFuture<PublishAck>>();
        for (Event event : events) {
            try {
                sent.add(stream.publishAsync("chat.v1." + event.type(),
                        event.payload().getBytes(StandardCharsets.UTF_8), PublishOptions.builder()
                                .expectedStream(NatsGateway.STREAM).messageId(event.eventId().toString()).build()));
            } catch (RuntimeException e) {
                sent.add(CompletableFuture.failedFuture(e));
            }
        }
        long deadline = System.nanoTime() + ACKS.toNanos();
        var acknowledged = new ArrayList<UUID>();
        var failed = new ArrayList<Event>();
        String error = null;
        for (int i = 0; i < events.size(); i++) {
            try {
                sent.get(i).get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                acknowledged.add(events.get(i).id());
            } catch (ExecutionException | TimeoutException | RuntimeException e) {
                failed.add(events.get(i));
                error = (e instanceof ExecutionException ? e.getCause() : e).getClass().getSimpleName();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        if (!failed.isEmpty()) {
            LOG.warn("{} chat events were not acknowledged by NATS ({})", failed.size(), error);
            nats.redeclare();
        }
        mark(tenantId, claim, acknowledged, failed, error);
        return failed.isEmpty();
    }

    // Only rows still under this claim: a lease that ran out belongs to whoever took it over
    private void mark(UUID tenantId, String claim, List<UUID> acknowledged, List<Event> failed, String error) {
        if (acknowledged.isEmpty() && failed.isEmpty()) {
            return;
        }
        scope.tenant(tenantId, () -> {
            if (!acknowledged.isEmpty()) {
                jdbc.sql("UPDATE platform.chat_outbox SET status = 'PUBLISHED', published_at = now(), "
                                + "locked_by = NULL, locked_until = NULL, last_error_code = NULL "
                                + "WHERE tenant_id = :tenant AND id IN (:ids) AND locked_by = :claim")
                        .param("tenant", tenantId).param("ids", acknowledged).param("claim", claim).update();
            }
            for (Event event : failed) {
                boolean last = event.attempts() >= MAX_ATTEMPTS;
                int marked = jdbc.sql("UPDATE platform.chat_outbox SET status = :status, locked_by = NULL, "
                                + "locked_until = NULL, last_error_code = :error, next_attempt_at = now() "
                                + "+ make_interval(secs => least(power(2, least(attempts, 6)), 60)) "
                                + "WHERE tenant_id = :tenant AND id = :id AND locked_by = :claim")
                        .param("status", last ? "DEAD" : "PENDING").param("error", error)
                        .param("tenant", tenantId).param("id", event.id()).param("claim", claim).update();
                if (last && marked == 1) {
                    dead.increment();
                    LOG.error("Chat event {} of tenant {} is DEAD after {} attempts", event.eventId(), tenantId,
                            event.attempts());
                }
            }
            return null;
        });
    }
}
