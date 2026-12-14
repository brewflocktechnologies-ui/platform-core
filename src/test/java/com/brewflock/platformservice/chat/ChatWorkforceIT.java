package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/** Lost access, capacity, counters and presence. */
class ChatWorkforceIT extends ChatAgentIT {

    @Autowired
    MeterRegistry meters;

    @Test
    void aRevokedMemberCannotAcceptOrClaimAndTheirWorkGoesBack() {
        Person agent = agent(3);
        admin.update("UPDATE platform.chat_agent SET max_pending_offers = 2 WHERE tenant_id = ?::uuid", tenant);
        String taken = conversation(visitor());
        String active = offered(taken);
        ok(accept(agent, active));
        String pending = conversation(visitor());
        String offer = offered(pending);
        String waiting = conversation(visitor());

        revokeMembership(agent);

        refused(accept(agent, offer), 403, "CHAT_FORBIDDEN");
        refused(claim(agent, entry(waiting)), 403, "CHAT_FORBIDDEN");
        refused(staff("POST", chat(workspace, "/conversations/" + taken + "/messages"), agent,
                message(UUID.randomUUID(), "x")), 403, "CHAT_FORBIDDEN");
        assertThat(ok(staff("GET", ME + "/offers", agent, null)).items()).isEmpty();

        sweeper.tick();

        assertThat(assignmentStatus(active)).isEqualTo("REVOKED");
        assertThat(assignmentStatus(offer)).isEqualTo("REVOKED");
        assertConsistent();
        assertThat(active(agent)).isZero();
        assertThat(reserved(agent)).isZero();
        assertThat(entry(taken)).isNotNull();
        assertThat(events("assignment.revoked")).isEqualTo(2);
        dispatcher.tick();
        assertThat(assignment(waiting)).isNull();
    }

    @Test
    void anAgentTakenOutOfTheInboxCannotAcceptOrClaim() {
        Person agent = agent(3);
        String pending = conversation(visitor());
        String offer = offered(pending);
        String waiting = conversation(visitor());

        join(agent, inbox, false);

        refused(accept(agent, offer), 409, "CHAT_AGENT_NOT_ELIGIBLE");
        refused(claim(agent, entry(waiting)), 409, "CHAT_AGENT_NOT_ELIGIBLE");
        refused(staff("GET", chat(workspace, "/inboxes/" + inbox + "/queue"), agent, null), 403, "CHAT_FORBIDDEN");
        sweeper.tick();
        assertThat(assignmentStatus(offer)).isEqualTo("REVOKED");
        assertConsistent();
        dispatcher.tick();
        assertThat(assignment(waiting)).isNull();
    }

    @Test
    void membershipRevokedWhileAcceptingLeavesNothingBehind() {
        for (int i = 0; i < 20; i++) {
            Person agent = agent(1);
            String id = conversation(visitor());
            String offer = offered(id);

            var accepted = CompletableFuture.supplyAsync(() -> accept(agent, offer));
            revokeMembership(agent);
            assertThat(accepted.join().status()).isIn(200, 403);
            sweeper.tick();

            assertThat(assignmentStatus(offer)).isEqualTo("REVOKED");
            assertThat(active(agent) + reserved(agent)).isZero();
            assertConsistent();
            ok(close(owner, id));
        }
    }

    @Test
    void loweringCapacityKeepsWhatIsHeldAndStopsNewWork() {
        Person agent = agent(3);
        String first = conversation(visitor());
        ok(accept(agent, offered(first)));
        String second = conversation(visitor());
        ok(accept(agent, offered(second)));

        enrol(agent, 1);

        String third = conversation(visitor());
        dispatcher.tick();
        assertThat(assignment(third)).isNull();
        refused(claim(agent, entry(third)), 409, "CHAT_CAPACITY_UNAVAILABLE");
        assertThat(active(agent)).isEqualTo(2);
        assertConsistent();
        ok(close(agent, first));
        dispatcher.tick();
        assertThat(assignment(third)).isNull();
        ok(close(agent, second));
        offered(third);
    }

    @Test
    void aWrongCounterIsReportedAndLeftAlone() {
        Person agent = agent(3);
        ok(accept(agent, offered(conversation(visitor()))));
        admin.update("UPDATE platform.chat_agent SET active_count = 3 WHERE tenant_id = ?::uuid", tenant);
        double before = meters.counter("chat.reconcile.mismatch").count();

        sweeper.tick();

        assertThat(meters.counter("chat.reconcile.mismatch").count()).isEqualTo(before + 1);
        assertThat(active(agent)).isEqualTo(3);
    }

    @Test
    void oneLiveSessionIsEnoughAndNoneStopsOffersButKeepsTheWork() {
        Person agent = agent(3);
        UUID second = UUID.randomUUID();
        heartbeat(agent, second);
        String held = conversation(visitor());
        ok(accept(agent, offered(held)));
        expireSessions(agent, second);
        sweeper.tick();
        assertThat(count("SELECT count(*) FROM platform.chat_agent_session WHERE tenant_id = ?::uuid "
                + "AND status = 'STALE'", tenant)).isEqualTo(1);
        assertThat(ok(staff("GET", ME, agent, null)).body()).containsEntry("connected", true);
        String next = conversation(visitor());
        String offer = offered(next);
        ok(decline(agent, offer));

        expireSessions(agent, null);
        sweeper.tick();

        String later = conversation(visitor());
        dispatcher.tick();
        assertThat(assignment(later)).isNull();
        refused(claim(agent, entry(later)), 409, "CHAT_AGENT_NOT_ELIGIBLE");
        assertThat(assignment(held)).isNotNull();
        assertThat(active(agent)).isEqualTo(1);
        assertThat(ok(staff("GET", ME, agent, null)).body()).containsEntry("connected", false);
        // And a new heartbeat brings them back
        heartbeat(agent, second);
        offered(later);
    }

    @Test
    void disablingAnInboxTheAgentIsNotInTellsAndDoesNothing() {
        Person stranger = member(workspace, "MEMBER");
        enrol(stranger, 1);

        refused(staff("PUT", chat(workspace, "/inboxes/" + inbox + "/agents/" + stranger.userId()), owner,
                "{\"enabled\":false}"), 404, "CHAT_NOT_FOUND");

        assertThat(count("SELECT count(*) FROM platform.chat_agent_inbox WHERE user_id = ?::uuid",
                stranger.userId())).isZero();
    }

    private void expireSessions(Person agent, UUID keep) {
        admin.update("UPDATE platform.chat_agent_session SET lease_expires_at = now() - interval '1 second' "
                + "WHERE tenant_id = ?::uuid AND user_id = ?::uuid AND client_session_id IS DISTINCT FROM ?::uuid",
                tenant, agent.userId(), keep == null ? null : keep.toString());
    }

    private void revokeMembership(Person agent) {
        admin.update("UPDATE platform.workspace_membership SET status = 'REVOKED' WHERE tenant_id = ?::uuid "
                + "AND workspace_id = ?::uuid AND user_id = ?::uuid", tenant, workspace, agent.userId());
    }
}
