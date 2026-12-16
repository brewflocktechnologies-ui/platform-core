package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.PlatformServiceApplication;
import com.brewflock.platformservice.TestIssuer;
import com.brewflock.platformservice.chat.internal.ChatWorkers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Commands that race for the same rows: one winner, counters change once. */
// Its races open more conversations from one site than the flood limit allows
@TestPropertySource(properties = "app.chat.anonymous-limit=100000")
class ChatRaceIT extends ChatAgentIT {

    private static final int ITERATIONS = 100;

    @Autowired
    ChatWorkers workers;

    @Test
    void capacityHoldsWithFiftyConversationsTenAgentsAndFiveDispatchers() {
        var agents = IntStream.range(0, 10).mapToObj(i -> agent(3)).toList();
        fiftyConversations();

        for (int round = 0; round < 20 && count(occupied(), tenant) < 30; round++) {
            together(5, i -> {
                dispatcher.tick();
                return i;
            });
            assertCapacity();
            var offers = admin.queryForList("SELECT id::text || ' ' || agent_user_id FROM platform.chat_assignment "
                    + "WHERE tenant_id = ?::uuid AND status = 'OFFERED'", String.class, tenant);
            together(offers.size(), i -> {
                String[] offer = offers.get(i).split(" ");
                return ok(accept(by(agents, offer[1]), offer[0]));
            });
        }
        together(5, i -> {
            dispatcher.tick();
            return i;
        });

        assertCapacity();
        assertThat(count(occupied(), tenant)).isEqualTo(30);
        assertThat(count("SELECT count(*) FROM platform.chat_queue_entry WHERE tenant_id = ?::uuid "
                + "AND status = 'WAITING'", tenant)).isEqualTo(20);
        assertConsistent();
    }

    @Test
    void claimsAndDispatchersTogetherStayWithinCapacity() {
        Person agent = agent(3);
        admin.update("UPDATE platform.chat_agent SET max_pending_offers = 50 WHERE tenant_id = ?::uuid", tenant);
        var entries = IntStream.range(0, 4).mapToObj(i -> visitor()).flatMap(session ->
                IntStream.range(0, 3).mapToObj(i -> entry(conversation(session)))).toList();

        var replies = together(entries.size() + 5, i -> {
            if (i < 5) {
                dispatcher.tick();
                return null;
            }
            return claim(agent, entries.get(i - 5));
        });

        assertThat(replies).filteredOn(reply -> reply != null && reply.status() != 200).allSatisfy(reply -> {
            assertThat(reply.status()).as(reply.text()).isEqualTo(409);
            assertThat(reply.string("code")).isIn("CHAT_CAPACITY_UNAVAILABLE", "CHAT_QUEUE_ENTRY_NOT_WAITING");
        });
        assertThat(count(occupied(), tenant)).isEqualTo(3);
        assertCapacity();
        assertConsistent();
    }

    @Test
    void anAcceptAndTheExpiryNeverBothWin() {
        Person agent = agent(3);
        String session = visitor();
        var outcomes = new HashMap<String, Integer>();
        for (int i = 0; i < ITERATIONS; i++) {
            // An agent who lets two offers run out is set AWAY
            status(agent, "AVAILABLE");
            String id = conversation(session);
            String offer = offered(id);
            admin.update("UPDATE platform.chat_assignment SET offer_expires_at = clock_timestamp() "
                    + "+ make_interval(secs => ?) WHERE id = ?::uuid",
                    ThreadLocalRandom.current().nextInt(5, 40) / 1000.0, offer);
            var accepted = CompletableFuture.supplyAsync(() -> accept(agent, offer));
            while (!accepted.isDone()) {
                expiry.tick();
            }
            while ("OFFERED".equals(assignmentStatus(offer))) {
                expiry.tick();
            }
            Reply reply = accepted.join();
            String status = assignmentStatus(offer);
            if (reply.status() == 200) {
                assertThat(status).isEqualTo("ACTIVE");
            } else {
                refused(reply, 409, "CHAT_OFFER_EXPIRED");
                assertThat(status).isEqualTo("EXPIRED");
            }
            outcomes.merge(status, 1, Integer::sum);
            assertConsistent();
            ok(close(owner, id));
        }
        assertThat(active(agent)).isZero();
        assertThat(reserved(agent)).isZero();
        assertThat(outcomes).as("both sides won at least once").containsKeys("ACTIVE", "EXPIRED");
    }

    @Test
    void aClaimAndAnOfferNeverBothTakeAnEntry() {
        Person picker = agent(3);
        agent(3);
        String session = visitor();
        for (int i = 0; i < ITERATIONS; i++) {
            String id = conversation(session);
            String entry = entry(id);
            int iteration = i;
            var claimed = CompletableFuture.supplyAsync(() -> {
                pause(iteration % 10);
                return claim(picker, entry);
            });
            dispatcher.tick();
            Reply reply = claimed.join();
            if (reply.status() != 200) {
                refused(reply, 409, "CHAT_QUEUE_ENTRY_NOT_WAITING");
            }
            assertThat(count("SELECT count(*) FROM platform.chat_assignment WHERE conversation_id = ?::uuid", id))
                    .isEqualTo(1);
            assertConsistent();
            ok(close(owner, id));
        }
        assertThat(count(occupied(), tenant)).isZero();
    }

    @Test
    void repeatedAcceptsCountOnce() {
        Person agent = agent(3);
        String session = visitor();
        for (int i = 0; i < ITERATIONS; i++) {
            String id = conversation(session);
            String offer = offered(id);
            var replies = together(4, n -> accept(agent, offer));
            assertThat(replies).allSatisfy(reply -> assertThat(reply.status()).as(reply.text()).isEqualTo(200));
            assertThat(active(agent)).isEqualTo(1);
            assertThat(reserved(agent)).isZero();
            ok(close(owner, id));
        }
        assertThat(events("assignment.accepted")).isEqualTo(ITERATIONS);
    }

    @Test
    void repeatedDeclinesCountOnce() {
        Person agent = agent(3);
        String session = visitor();
        for (int i = 0; i < ITERATIONS; i++) {
            String id = conversation(session);
            String offer = offered(id);
            var replies = together(4, n -> decline(agent, offer));
            assertThat(replies).allSatisfy(reply -> assertThat(reply.status()).as(reply.text()).isEqualTo(200));
            assertThat(reserved(agent)).isZero();
            assertConsistent();
            ok(close(owner, id));
        }
        assertThat(events("assignment.declined")).isEqualTo(ITERATIONS);
    }

    @Test
    void repeatedClosesAndTransfersReleaseOnce() {
        Person agent = agent(3);
        String other = inbox(workspace, "billing");
        String session = visitor();
        for (int i = 0; i < ITERATIONS; i++) {
            String kept = conversation(session);
            ok(accept(agent, offered(kept)));
            String id = conversation(session);
            ok(accept(agent, offered(id)));

            // The assignee and the supervisor, and the customer, all at once
            List<Supplier<Reply>> closes = List.of(() -> close(agent, id), () -> close(agent, id),
                    () -> close(owner, id), () -> widget("POST", "/conversations/" + id + "/close", session, null));
            assertThat(together(closes.size(), n -> closes.get(n).get()))
                    .allSatisfy(reply -> assertThat(reply.status()).as(reply.text()).isEqualTo(200));
            // One slot freed, not two: the other conversation still counts
            assertThat(active(agent)).isEqualTo(1);

            var transfers = together(3, n -> transfer(agent, kept, other));
            assertThat(transfers).filteredOn(reply -> reply.status() == 200).hasSize(1);
            assertThat(transfers).filteredOn(reply -> reply.status() != 200)
                    .allSatisfy(reply -> refused(reply, 403, "CHAT_NOT_ASSIGNED"));
            assertThat(active(agent)).isZero();
            assertConsistent();
            ok(close(owner, kept));
        }
        assertThat(events("conversation.transferred")).isEqualTo(ITERATIONS);
        assertThat(events("conversation.closed")).isEqualTo(2 * ITERATIONS);
    }

    @Test
    void aCloseAndANewOfferLeaveNothingHeld() {
        agent(3);
        String session = visitor();
        for (int i = 0; i < ITERATIONS; i++) {
            String id = conversation(session);
            int iteration = i;
            var closed = CompletableFuture.supplyAsync(() -> {
                pause(iteration % 10);
                return widget("POST", "/conversations/" + id + "/close", session, null);
            });
            dispatcher.tick();
            ok(closed.join());
            assertThat(assignment(id)).isNull();
            assertConsistent();
        }
    }

    @Test
    void aSendAndATransferAreInOneOrder() {
        Person agent = agent(3);
        String other = inbox(workspace, "billing");
        String session = visitor();
        for (int i = 0; i < ITERATIONS; i++) {
            String id = conversation(session);
            ok(accept(agent, offered(id)));
            int iteration = i;
            var sent = CompletableFuture.supplyAsync(() -> {
                pause(iteration % 10);
                return staff("POST", chat(workspace, "/conversations/" + id + "/messages"), agent,
                        message(UUID.randomUUID(), "reply"));
            });
            pause((iteration / 10) % 10);
            ok(transfer(owner, id, other));
            Reply reply = sent.join();
            if (reply.status() != 201) {
                refused(reply, 403, "CHAT_NOT_ASSIGNED");
            }
            // A stored reply was written while the agent still had the conversation, so before the transfer
            assertThat(count("SELECT count(*) FROM platform.chat_outbox m JOIN platform.chat_outbox t "
                    + "ON t.aggregate_id = m.aggregate_id AND t.event_type = 'conversation.transferred' "
                    + "WHERE m.aggregate_id = ?::uuid AND m.event_type = 'message.created' AND m.aggregate_version > 0 "
                    + "AND m.payload->'data'->>'seq' <> '1' AND (m.aggregate_version >= t.aggregate_version "
                    + "OR m.payload->'data'->>'agentUserId' IS DISTINCT FROM ?)", id, agent.userId())).isZero();
            ok(close(owner, id));
        }
    }

    @Test
    void twoInstancesRunTheirWorkersWithoutBreakingAnything() throws Exception {
        assertThat(workers.isRunning()).isFalse();
        var agents = IntStream.range(0, 4).mapToObj(i -> agent(2)).toList();
        try (var first = instance(); var second = instance()) {
            assertThat(first.getBean(ChatWorkers.class).isRunning()).isTrue();
            assertThat(second.getBean(ChatWorkers.class).isRunning()).isTrue();
            for (int i = 0; i < 4; i++) {
                String session = visitor();
                conversation(session);
                conversation(session);
                conversation(session);
            }
            long deadline = System.nanoTime() + 30_000_000_000L;
            while (count("SELECT count(*) FROM platform.chat_assignment WHERE tenant_id = ?::uuid "
                    + "AND status = 'ACTIVE'", tenant) < 8) {
                assertThat(System.nanoTime()).as("all slots taken within 30 s").isLessThan(deadline);
                var offers = new ArrayList<>(admin.queryForList("SELECT id::text || ' ' || agent_user_id "
                        + "FROM platform.chat_assignment WHERE tenant_id = ?::uuid AND status = 'OFFERED'",
                        String.class, tenant));
                offers.forEach(offer -> ok(accept(by(agents, offer.split(" ")[1]), offer.split(" ")[0])));
                assertCapacity();
                Thread.sleep(100);
            }
        }
        assertCapacity();
        assertConsistent();
        assertThat(count("SELECT count(*) FROM platform.chat_queue_entry WHERE tenant_id = ?::uuid "
                + "AND status = 'WAITING'", tenant)).isEqualTo(4);
    }

    private static ConfigurableApplicationContext instance() {
        var properties = new HashMap<String, Object>();
        TestIssuer.register((name, value) -> properties.put(name, value.get()));
        properties.put("app.chat.workers-enabled", "true");
        properties.put("server.port", "0");
        var arguments = properties.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue())
                .toArray(String[]::new);
        return new SpringApplicationBuilder(PlatformServiceApplication.class).run(arguments);
    }

    private void fiftyConversations() {
        for (int i = 0; i < 10; i++) {
            String session = visitor();
            together(5, n -> conversation(session));
        }
    }

    private static Person by(List<Person> agents, String userId) {
        return agents.stream().filter(agent -> agent.userId().equals(userId)).findFirst().orElseThrow();
    }

    private static String occupied() {
        return "SELECT count(*) FROM platform.chat_assignment WHERE tenant_id = ?::uuid "
                + "AND status IN ('OFFERED', 'ACTIVE')";
    }

    private void assertCapacity() {
        assertThat(admin.queryForList("SELECT a.agent_user_id::text FROM platform.chat_assignment a "
                + "JOIN platform.chat_agent g ON g.tenant_id = a.tenant_id AND g.user_id = a.agent_user_id "
                + "WHERE a.tenant_id = ?::uuid AND a.status IN ('OFFERED', 'ACTIVE') "
                + "GROUP BY a.agent_user_id, g.max_concurrent HAVING count(*) > g.max_concurrent",
                String.class, tenant)).isEmpty();
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
