package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.chat.internal.events.NatsGateway;
import io.micrometer.core.instrument.MeterRegistry;
import io.nats.client.JetStreamApiException;
import io.nats.client.api.MessageInfo;
import io.nats.client.api.StreamConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** From the outbox to the stream: at least once, without losing or burning anything. */
class ChatOutboxIT extends ChatEventsIT {

    @Autowired
    MeterRegistry meters;

    @Test
    void everyStateChangeIsPublishedOnceAndCarriesIdsOnly() throws Exception {
        String other = inbox(workspace, "billing");
        Person agent = agent(3);
        String session = visitor();
        String id = created(widget("POST", "/conversations", session,
                message(UUID.randomUUID(), "very private words")));
        ok(accept(agent, offered(id)));
        assertThat(staff("POST", chat(workspace, "/conversations/" + id + "/messages"), agent,
                message(UUID.randomUUID(), "a private answer")).status()).isEqualTo(201);
        ok(transfer(agent, id, other));
        ok(close(owner, id));

        relayAll();

        var rows = rows();
        assertThat(rows).extracting(row -> row.get("event_type")).contains("conversation.created",
                "message.created", "queue.entry.created", "assignment.offered", "assignment.accepted",
                "assignment.released", "conversation.transferred", "conversation.closed");
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("status")).isEqualTo("PUBLISHED");
            assertThat(row.get("attempts")).isEqualTo(1);
            assertThat((String) row.get("payload")).doesNotContain("private", "Vera");
        });
        List<MessageInfo> published = published();
        assertThat(published).extracting(info -> info.getHeaders().getFirst("Nats-Msg-Id") + " " + info.getSubject())
                .containsExactlyInAnyOrderElementsOf(rows.stream()
                        .map(row -> row.get("event_id") + " chat.v1." + row.get("event_type")).toList());
        assertThat(published).allSatisfy(info ->
                assertThat(new String(info.getData(), StandardCharsets.UTF_8)).doesNotContain("private"));
    }

    @Test
    void theEventsOfEveryTenantAreRelayed() throws Exception {
        conversation(visitor());
        String first = tenant;
        aWorkspaceWithAWidget();
        conversation(visitor());

        until(relay::tick, () -> count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id IN (?::uuid, "
                + "?::uuid) AND status <> 'PUBLISHED'", first, tenant) == 0);

        assertThat(published()).hasSize((int) count("SELECT count(*) FROM platform.chat_outbox "
                + "WHERE tenant_id IN (?::uuid, ?::uuid)", first, tenant));
    }

    @Test
    void whileNatsIsDownRequestsSucceedAndNoAttemptIsSpentThenItDrains() throws Exception {
        conversation(visitor());
        relayAll();
        NATS_PROXY.down();
        pause(500);

        String session = visitor();
        String id = conversation(session);
        assertThat(widget("POST", "/conversations/" + id + "/messages", session,
                message(UUID.randomUUID(), "still here")).status()).isEqualTo(201);
        for (int i = 0; i < 3; i++) {
            due();
            relay.tick();
        }

        long waiting = outbox("PENDING");
        assertThat(waiting).isPositive();
        assertThat(count("SELECT coalesce(sum(attempts), 0) FROM platform.chat_outbox WHERE tenant_id = ?::uuid "
                + "AND status = 'PENDING'", tenant)).isZero();

        NATS_PROXY.up();
        relayAll();
        assertThat(outbox("PENDING")).isZero();
        assertThat(published()).hasSize((int) outbox("PUBLISHED"));
    }

    @Test
    void anExpiredLeaseIsPublishedAgainAndTheStreamDropsTheCopyWhileALiveOneIsLeftAlone() throws Exception {
        conversation(visitor());
        relayAll();
        int copies = published().size();

        // Another instance holds them
        admin.update("UPDATE platform.chat_outbox SET status = 'PROCESSING', locked_by = 'other', "
                + "locked_until = now() + interval '1 minute' WHERE tenant_id = ?::uuid", tenant);
        due();
        relay.tick();
        assertThat(outbox("PROCESSING")).isEqualTo(copies);
        assertThat(count("SELECT count(*) FROM platform.chat_pending_work WHERE tenant_id = ?::uuid "
                + "AND kind = 'OUTBOX' AND due_at > now()", tenant)).as("due when the lease ends").isOne();

        // It died after the acknowledgement and before marking the rows
        admin.update("UPDATE platform.chat_outbox SET locked_until = now() - interval '1 second' "
                + "WHERE tenant_id = ?::uuid", tenant);
        relayAll();

        assertThat(rows()).allSatisfy(row -> assertThat(row.get("attempts")).isEqualTo(2));
        assertThat(published()).hasSize(copies);
    }

    @Test
    void anUnacknowledgedPublishBacksOffAndTheThirtiethIsTheLast() throws Exception {
        conversation(visitor());
        relayAll();
        conversation(visitor());
        admin.update("UPDATE platform.chat_outbox SET attempts = 29 WHERE tenant_id = ?::uuid AND id = "
                + "(SELECT id FROM platform.chat_outbox WHERE tenant_id = ?::uuid AND status = 'PENDING' LIMIT 1)",
                tenant, tenant);
        long pending = outbox("PENDING");
        double dead = meters.counter("chat.outbox.dead").count();
        jetStream().deleteStream(NatsGateway.STREAM);

        due();
        relay.tick();

        assertThat(outbox("DEAD")).isOne();
        assertThat(meters.counter("chat.outbox.dead").count()).isEqualTo(dead + 1);
        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid AND status = 'PENDING' "
                + "AND attempts = 1 AND next_attempt_at > now() AND last_error_code IS NOT NULL", tenant))
                .isEqualTo(pending - 1);

        // The stream is declared again, and what is left goes out; the dead one waits for an operator
        admin.update("UPDATE platform.chat_outbox SET next_attempt_at = now() WHERE tenant_id = ?::uuid", tenant);
        relayAll();
        assertThat(published()).hasSize((int) pending - 1);
        assertThat(outbox("DEAD")).isOne();
    }

    @Test
    void aStreamThatHoldsSomethingElseIsLeftAlone() throws Exception {
        conversation(visitor());
        relayAll();
        jetStream().deleteStream(NatsGateway.STREAM);
        jetStream().addStream(StreamConfiguration.builder().name(NatsGateway.STREAM).subjects("other.>").build());
        try {
            // A reconnect makes the application look again
            NATS_PROXY.down();
            pause(500);
            NATS_PROXY.up();
            conversation(visitor());
            for (int i = 0; i < 30; i++) {
                due();
                relay.tick();
                pause(100);
            }

            assertThat(jetStream().getStreamInfo(NatsGateway.STREAM).getConfiguration().getSubjects())
                    .containsExactly("other.>");
            assertThat(outbox("PENDING")).isPositive();
            assertThat(count("SELECT coalesce(sum(attempts), 0) FROM platform.chat_outbox WHERE tenant_id = ?::uuid "
                    + "AND status = 'PENDING'", tenant)).isZero();
        } finally {
            jetStream().deleteStream(NatsGateway.STREAM);
            NATS_PROXY.down();
            pause(500);
            NATS_PROXY.up();
        }
        relayAll();
    }

    private List<Map<String, Object>> rows() {
        return admin.queryForList("SELECT event_id::text, event_type, status, attempts, payload::text "
                + "FROM platform.chat_outbox WHERE tenant_id = ?::uuid", tenant);
    }

    private static List<MessageInfo> published() throws IOException, JetStreamApiException {
        var state = jetStream().getStreamInfo(NatsGateway.STREAM).getStreamState();
        var messages = new ArrayList<MessageInfo>();
        for (long seq = state.getFirstSequence(); state.getMsgCount() > 0 && seq <= state.getLastSequence(); seq++) {
            messages.add(jetStream().getMessage(NatsGateway.STREAM, seq));
        }
        return messages;
    }

    private static String created(Reply reply) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(201);
        return reply.string("id");
    }
}
