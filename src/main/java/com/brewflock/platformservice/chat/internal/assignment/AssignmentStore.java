package com.brewflock.platformservice.chat.internal.assignment;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * The rows that move together when work changes hands, and their one lock order: queue entry, conversation,
 * assignment, agent; chat_pending_work last. Take them in that order, skipping what is not needed, and never go
 * back. Every method belongs to a tenant transaction; a row that is not as expected restarts it.
 */
@Component
public class AssignmentStore {

    /** A conversation under its lock. */
    public record Conversation(UUID workspaceId, UUID inboxId, String lifecycle) {

        public boolean open() {
            return "OPEN".equals(lifecycle);
        }
    }

    /** An assignment. Only its status changes, so the rest may be read before it is locked. */
    public record Held(UUID id, UUID conversationId, UUID queueEntryId, UUID agentUserId, String status) {

        public boolean offered() {
            return "OFFERED".equals(status);
        }

        public boolean active() {
            return "ACTIVE".equals(status);
        }
    }

    /** What a conversation has now, all of it locked. {@code held} is its offer or assignment, or null. */
    public record Current(Conversation conversation, UUID entryId, Held held) {
    }

    private record Ids(UUID entry, UUID assignment) {
    }

    private final JdbcClient jdbc;
    private final MeterRegistry meters;

    AssignmentStore(JdbcClient jdbc, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.meters = meters;
    }

    /**
     * Locks what a conversation has: the ids are read unlocked, locked in order and read again. If they changed
     * meanwhile, the whole transaction starts again.
     */
    public Current lockCurrent(UUID tenantId, UUID conversationId) {
        Ids seen = current(tenantId, conversationId);
        if (seen.entry() != null) {
            lockEntry(tenantId, seen.entry());
        }
        Conversation conversation = lockConversation(tenantId, conversationId);
        Held held = seen.assignment() == null ? null : lockAssignment(tenantId, seen.assignment());
        if (!Objects.equals(seen, current(tenantId, conversationId))) {
            throw changed();
        }
        if (held != null) {
            lockAgent(tenantId, held.agentUserId());
        }
        return new Current(conversation, seen.entry(), held);
    }

    private Ids current(UUID tenantId, UUID conversationId) {
        return jdbc.sql("SELECT (SELECT id FROM platform.chat_queue_entry WHERE tenant_id = :tenant "
                        + "AND conversation_id = :conversation AND status IN ('WAITING', 'OFFERED')) entry_id, "
                        + "(SELECT id FROM platform.chat_assignment WHERE tenant_id = :tenant "
                        + "AND conversation_id = :conversation AND status IN ('OFFERED', 'ACTIVE')) assignment_id")
                .param("tenant", tenantId).param("conversation", conversationId)
                .query((rs, i) -> new Ids(rs.getObject("entry_id", UUID.class),
                        rs.getObject("assignment_id", UUID.class))).single();
    }

    /** The entry's status, as it is under the lock. */
    String lockEntry(UUID tenantId, UUID entryId) {
        return jdbc.sql("SELECT status FROM platform.chat_queue_entry WHERE tenant_id = :tenant AND id = :id "
                        + "FOR NO KEY UPDATE")
                .param("tenant", tenantId).param("id", entryId).query(String.class).single();
    }

    Conversation lockConversation(UUID tenantId, UUID conversationId) {
        return jdbc.sql("SELECT workspace_id, inbox_id, lifecycle FROM platform.chat_conversation "
                        + "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                .param("tenant", tenantId).param("id", conversationId)
                .query((rs, i) -> new Conversation(rs.getObject("workspace_id", UUID.class),
                        rs.getObject("inbox_id", UUID.class), rs.getString("lifecycle"))).single();
    }

    Held lockAssignment(UUID tenantId, UUID assignmentId) {
        return jdbc.sql("SELECT conversation_id, queue_entry_id, agent_user_id, status "
                        + "FROM platform.chat_assignment WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                .param("tenant", tenantId).param("id", assignmentId)
                .query((rs, i) -> new Held(assignmentId, rs.getObject("conversation_id", UUID.class),
                        rs.getObject("queue_entry_id", UUID.class), rs.getObject("agent_user_id", UUID.class),
                        rs.getString("status"))).single();
    }

    /** The agent's workforce status, under the lock on their counters; null if not enrolled. */
    String lockAgent(UUID tenantId, UUID userId) {
        return jdbc.sql("SELECT workforce_status FROM platform.chat_agent WHERE tenant_id = :tenant "
                        + "AND user_id = :user FOR NO KEY UPDATE")
                .param("tenant", tenantId).param("user", userId).query(String.class).optional().orElse(null);
    }

    /**
     * Somebody who lets two offers in a row run out is not at their desk, whatever their browser still sends: they
     * are set AWAY until they choose AVAILABLE again. Under the agent's lock, which ending the offer took.
     */
    void awayIfOffersGoUnanswered(UUID tenantId, UUID userId) {
        jdbc.sql("UPDATE platform.chat_agent SET workforce_status = 'AWAY', version = version + 1 "
                        + "WHERE tenant_id = :tenant AND user_id = :user AND workforce_status = 'AVAILABLE' "
                        + "AND 2 = (SELECT count(*) FROM (SELECT status FROM platform.chat_assignment "
                        + "WHERE tenant_id = :tenant AND agent_user_id = :user "
                        + "AND offered_at > clock_timestamp() - interval '10 minutes' "
                        + "ORDER BY offered_at DESC LIMIT 2) latest WHERE status = 'EXPIRED')")
                .param("tenant", tenantId).param("user", userId).update();
    }

    boolean connected(UUID tenantId, UUID userId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM platform.chat_agent_session WHERE tenant_id = :tenant "
                        + "AND user_id = :user AND status = 'CONNECTED' AND lease_expires_at > clock_timestamp())")
                .param("tenant", tenantId).param("user", userId).query(Boolean.class).single();
    }

    boolean inInbox(UUID tenantId, UUID inboxId, UUID userId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM platform.chat_agent_inbox WHERE tenant_id = :tenant "
                        + "AND inbox_id = :inbox AND user_id = :user AND enabled)")
                .param("tenant", tenantId).param("inbox", inboxId).param("user", userId)
                .query(Boolean.class).single();
    }

    /**
     * Ends an offer and lets its entry wait again, unless it is no longer an offer or {@code when} (SQL of this
     * package, never input) does not hold. Locks held: entry, conversation, assignment.
     */
    boolean endOffer(UUID tenantId, Held held, String status, String when) {
        int ended = jdbc.sql("UPDATE platform.chat_assignment SET status = :status, released_at = clock_timestamp() "
                        + "WHERE tenant_id = :tenant AND id = :id AND status = 'OFFERED' AND " + when)
                .param("status", status).param("tenant", tenantId).param("id", held.id()).update();
        if (ended == 0) {
            return false;
        }
        free(tenantId, held.agentUserId(), "reserved_count");
        one(jdbc.sql("UPDATE platform.chat_queue_entry SET status = 'WAITING', version = version + 1, "
                        + "next_attempt_at = now() + least(attempt_count * 5, 60) * interval '1 second', "
                        + "last_declined_user_id = coalesce(CAST(:declined AS uuid), last_declined_user_id) "
                        + "WHERE tenant_id = :tenant AND id = :id AND status = 'OFFERED'")
                .param("declined", "REVOKED".equals(status) ? null : held.agentUserId())
                .param("tenant", tenantId).param("id", held.queueEntryId()).update());
        handling(tenantId, held.conversationId(), "QUEUED");
        count(status);
        return true;
    }

    /**
     * Takes an offer or assignment away for good, and the agent out of the conversation. The queue entry and
     * the conversation are the caller's to move. Locks held: from {@link #lockCurrent}.
     */
    public void release(UUID tenantId, Held held, String status) {
        one(jdbc.sql("UPDATE platform.chat_assignment SET status = :status, released_at = clock_timestamp() "
                        + "WHERE tenant_id = :tenant AND id = :id AND status = :was")
                .param("status", status).param("tenant", tenantId).param("id", held.id())
                .param("was", held.status()).update());
        free(tenantId, held.agentUserId(), held.offered() ? "reserved_count" : "active_count");
        jdbc.sql("UPDATE platform.chat_participant SET left_at = clock_timestamp() WHERE tenant_id = :tenant "
                        + "AND conversation_id = :conversation AND user_id = :user AND left_at IS NULL")
                .param("tenant", tenantId).param("conversation", held.conversationId())
                .param("user", held.agentUserId()).update();
    }

    // Never below zero: a wrong counter is for the reconciliation to report, not a reason to keep the work
    private void free(UUID tenantId, UUID userId, String counter) {
        one(jdbc.sql("UPDATE platform.chat_agent SET " + counter + " = greatest(" + counter + " - 1, 0), "
                        + "version = version + 1 WHERE tenant_id = :tenant AND user_id = :user")
                .param("tenant", tenantId).param("user", userId).update());
    }

    /** The agent's side of the conversation: joins it, or comes back to it. */
    void join(UUID tenantId, UUID workspaceId, UUID conversationId, UUID userId) {
        jdbc.sql("INSERT INTO platform.chat_participant "
                        + "(tenant_id, workspace_id, conversation_id, participant_type, user_id) "
                        + "VALUES (:tenant, :workspace, :conversation, 'AGENT', :user) "
                        + "ON CONFLICT (tenant_id, conversation_id, user_id) WHERE user_id IS NOT NULL "
                        + "DO UPDATE SET left_at = NULL")
                .param("tenant", tenantId).param("workspace", workspaceId).param("conversation", conversationId)
                .param("user", userId).update();
    }

    void consume(UUID tenantId, UUID entryId, String from) {
        one(jdbc.sql("UPDATE platform.chat_queue_entry SET status = 'CONSUMED', version = version + 1 "
                        + "WHERE tenant_id = :tenant AND id = :id AND status = :from")
                .param("tenant", tenantId).param("id", entryId).param("from", from).update());
    }

    /** Cancels a current entry. */
    public void cancel(UUID tenantId, UUID entryId) {
        one(jdbc.sql("UPDATE platform.chat_queue_entry SET status = 'CANCELLED', version = version + 1 "
                        + "WHERE tenant_id = :tenant AND id = :id AND status IN ('WAITING', 'OFFERED')")
                .param("tenant", tenantId).param("id", entryId).update());
    }

    /** A new place at the back of an inbox's queue. */
    public UUID enqueue(UUID tenantId, UUID workspaceId, UUID inboxId, UUID conversationId) {
        return jdbc.sql("INSERT INTO platform.chat_queue_entry (tenant_id, workspace_id, inbox_id, conversation_id) "
                        + "VALUES (:tenant, :workspace, :inbox, :conversation) RETURNING id")
                .param("tenant", tenantId).param("workspace", workspaceId).param("inbox", inboxId)
                .param("conversation", conversationId).query(UUID.class).single();
    }

    /** Who has an open conversation now; every such change is a new version of it. */
    void handling(UUID tenantId, UUID conversationId, String state) {
        one(jdbc.sql("UPDATE platform.chat_conversation SET handling_state = :state, version = version + 1 "
                        + "WHERE tenant_id = :tenant AND id = :id AND lifecycle = 'OPEN'")
                .param("state", state).param("tenant", tenantId).param("id", conversationId).update());
    }

    /** Counted once the transaction that did it has committed. */
    void count(String outcome) {
        var counter = meters.counter("chat.offers", "outcome", outcome.toLowerCase(Locale.ROOT));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                counter.increment();
            }
        });
    }

    /** A conditional update that did not find its row: someone else changed it, so start again. */
    static void one(int rows) {
        if (rows != 1) {
            throw changed();
        }
    }

    private static PessimisticLockingFailureException changed() {
        return new PessimisticLockingFailureException("The rows changed under this transaction");
    }
}
