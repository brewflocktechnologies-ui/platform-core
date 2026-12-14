package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.PlatformDatabase;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/** Work produced while a worker is about to say "nothing left" is not forgotten. */
class ChatPendingWorkIT extends ChatAgentIT {

    @Test
    void workProducedDuringARearmStaysDue() throws Exception {
        agent(3);
        String id = conversation(visitor());
        // Nothing to do: the entry is not waiting, but the tenant is still marked due
        admin.update("UPDATE platform.chat_queue_entry SET status = 'CANCELLED' WHERE conversation_id = ?::uuid", id);

        try (Connection producer = PlatformDatabase.start().admin().getDataSource().getConnection();
             var statement = producer.createStatement()) {
            producer.setAutoCommit(false);
            // What a producer does: its change, then the note, not yet committed
            statement.executeUpdate("UPDATE platform.chat_queue_entry SET status = 'WAITING' "
                    + "WHERE conversation_id = '" + id + "'");
            statement.executeUpdate("UPDATE platform.chat_pending_work SET due_at = LEAST(due_at, now()) "
                    + "WHERE tenant_id = '" + tenant + "' AND kind = 'DISPATCH'");

            var tick = CompletableFuture.runAsync(dispatcher::tick);
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (count("SELECT count(*) FROM pg_stat_activity WHERE usename = 'platform_app' "
                    + "AND wait_event_type = 'Lock'") == 0) {
                assertThat(System.nanoTime()).as("the rearm waits for the producer").isLessThan(deadline);
                Thread.sleep(20);
            }
            producer.commit();
            tick.join();
        }

        assertThat(count("SELECT count(*) FROM platform.chat_pending_work WHERE tenant_id = ?::uuid "
                + "AND kind = 'DISPATCH' AND due_at IS NOT NULL", tenant)).isEqualTo(1);
        dispatcher.tick();
        assertThat(assignment(id)).isNotNull();
    }

    @Test
    void workNobodyCanTakeIsNotDueAtOnceUntilAnAgentIsThere() {
        String id = conversation(visitor());

        dispatcher.tick();

        assertThat(count("SELECT count(*) FROM platform.chat_pending_work WHERE tenant_id = ?::uuid "
                + "AND kind = 'DISPATCH' AND due_at > now()", tenant)).isEqualTo(1);
        // Arriving brings it forward, so the offer does not wait for the delay
        agent(1);
        dispatcher.tick();
        assertThat(assignment(id)).isNotNull();
    }

    @Test
    void acceptingAnOfferBringsTheBlockedWorkForward() {
        Person agent = agent(3);
        String first = conversation(visitor());
        String second = conversation(visitor());
        String offer = offered(first);
        // One pending offer at a time: the second waits, and the pass that finds that out backs off
        dispatcher.tick();
        assertThat(assignment(second)).isNull();

        ok(accept(agent, offer));

        assertThat(offered(second)).isNotNull();
    }

    @Test
    void workOfAnUnavailableTenantIsNotDueAtOnce() {
        agent(3);
        String id = conversation(visitor());
        admin.update("UPDATE platform.tenant SET status = 'SUSPENDED' WHERE id = ?::uuid", tenant);

        dispatcher.tick();

        assertThat(assignment(id)).isNull();
        assertThat(count("SELECT count(*) FROM platform.chat_pending_work WHERE tenant_id = ?::uuid "
                + "AND kind = 'DISPATCH' AND due_at > now()", tenant)).isEqualTo(1);
    }

    @Test
    void theNoteIsClearedWhenNothingIsLeft() {
        agent(3);
        String id = conversation(visitor());
        offered(id);

        assertThat(count("SELECT count(*) FROM platform.chat_pending_work WHERE tenant_id = ?::uuid "
                + "AND kind = 'DISPATCH' AND due_at IS NOT NULL", tenant)).isZero();
    }
}
