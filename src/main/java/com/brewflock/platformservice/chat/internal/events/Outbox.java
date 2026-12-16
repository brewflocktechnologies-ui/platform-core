package com.brewflock.platformservice.chat.internal.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * What a change leaves behind, in its own transaction: events to publish (chat_outbox) and notes that a
 * worker has something to do (chat_pending_work).
 */
@Component
public class Outbox {

    private static final Logger LOG = LoggerFactory.getLogger(Outbox.class);

    // The whole envelope of the contract, built from the conversation's row as this transaction left it.
    // agentUserId and assignmentId are those given, else of the current offer or assignment. Ids only, never text
    private static final String INSERT = """
            INSERT INTO platform.chat_outbox
                (tenant_id, event_id, aggregate_type, aggregate_id, aggregate_version, event_type, correlation_id,
                 payload)
            SELECT c.tenant_id, e.id, 'conversation', c.id, c.version, CAST(:type AS text),
                CAST(:correlation AS uuid), jsonb_build_object(
                'eventId', e.id, 'eventType', CAST(:type AS text), 'eventVersion', 1,
                'tenantId', c.tenant_id, 'workspaceId', c.workspace_id,
                'aggregate', jsonb_build_object('type', 'conversation', 'id', c.id, 'version', c.version),
                'occurredAt', to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                'correlationId', CAST(:correlation AS uuid),
                'data', jsonb_build_object('conversationId', c.id, 'inboxId', c.inbox_id, 'contactId', c.contact_id,
                    'agentUserId', coalesce(CAST(:agent AS uuid), a.agent_user_id),
                    'assignmentId', coalesce(CAST(:assignment AS uuid), a.id),
                    'queueEntryId', CAST(:entry AS uuid), 'fromInboxId', CAST(:from AS uuid),
                    'messageId', CAST(:message AS uuid), 'seq', CAST(:seq AS bigint),
                    'kind', CAST(:kind AS text), 'by', CAST(:by AS text)))
            FROM platform.chat_conversation c
            CROSS JOIN (SELECT gen_random_uuid() AS id) e
            LEFT JOIN platform.chat_assignment a ON a.tenant_id = c.tenant_id AND a.conversation_id = c.id
                AND a.status IN ('OFFERED', 'ACTIVE')
            WHERE c.tenant_id = :tenant AND c.id = :conversation
            """;

    private final JdbcClient jdbc;

    Outbox(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code queueEntryId}, {@code messageId} and {@code seq} are null where the event has none. */
    public void add(UUID tenantId, UUID conversationId, String type, UUID queueEntryId, UUID messageId, Long seq) {
        insert(tenantId, conversationId, type, queueEntryId, messageId, seq, null, null, null, null, null);
    }

    /**
     * A cursor that moved forward: {@code kind} is read or delivered, {@code by} is customer or agent (who moved
     * it, so who is told) and {@code seq} the cursor's new value.
     */
    public void receipt(UUID tenantId, UUID conversationId, String kind, String by, long seq) {
        insert(tenantId, conversationId, "receipt.updated", null, null, seq, null, null, null, kind, by);
    }

    /**
     * For an event about an assignment that has ended, which the conversation no longer points at.
     * {@code fromInboxId} is that of a transfer, else null.
     */
    public void ended(UUID tenantId, UUID conversationId, String type, UUID queueEntryId, UUID agentUserId,
                      UUID assignmentId, UUID fromInboxId) {
        insert(tenantId, conversationId, type, queueEntryId, null, null, agentUserId, assignmentId, fromInboxId, null,
                null);
    }

    private void insert(UUID tenantId, UUID conversationId, String type, UUID queueEntryId, UUID messageId, Long seq,
                        UUID agentUserId, UUID assignmentId, UUID fromInboxId, String kind, String by) {
        jdbc.sql(INSERT).param("tenant", tenantId).param("conversation", conversationId).param("type", type)
                .param("entry", queueEntryId).param("message", messageId).param("seq", seq)
                .param("agent", agentUserId).param("assignment", assignmentId).param("from", fromInboxId)
                .param("kind", kind).param("by", by).param("correlation", correlationId()).update();
    }

    // The request's trace id, which its log lines carry too: 32 hex digits, so it is a uuid. Null for a worker
    static String correlationId() {
        String trace = MDC.get("traceId");
        return trace != null && trace.length() == 32 ? trace : null;
    }

    /**
     * Must be the transaction's last statements, the kinds in the order DISPATCH, OFFER_EXPIRY, OUTBOX,
     * PRESENCE: the rows are shared by the whole tenant, so their locks are held as briefly as possible.
     */
    public void due(UUID tenantId, String... kinds) {
        // ponytail: one row per tenant and kind serialises commit tails; partition it if measurements say so
        for (String kind : kinds) {
            jdbc.sql("INSERT INTO platform.chat_pending_work (tenant_id, kind, due_at) "
                            + "VALUES (:tenant, :kind, now()) ON CONFLICT (tenant_id, kind) "
                            + "DO UPDATE SET due_at = LEAST(chat_pending_work.due_at, excluded.due_at)")
                    .param("tenant", tenantId).param("kind", kind).update();
        }
    }

    /**
     * For a worker, outside any transaction: the one read that needs no tenant. A tenant whose work fails is
     * logged and stays due; the others are still done.
     */
    public void forDueTenants(String kind, Consumer<UUID> work) {
        var tenants = jdbc.sql("SELECT tenant_id FROM platform.chat_pending_work "
                        + "WHERE kind = :kind AND due_at <= now() ORDER BY due_at LIMIT 100")
                .param("kind", kind).query(UUID.class).list();
        for (UUID tenantId : tenants) {
            try {
                work.accept(tenantId);
            } catch (RuntimeException e) {
                LOG.error("{} work of tenant {} failed", kind, tenantId, e);
            }
        }
    }

    /**
     * After a worker's work, in a tenant transaction of its own: when it is next due. {@code next} selects one
     * timestamp from the work that is left, null when there is none. The row is locked first, so that a producer
     * has either committed, and {@code next} sees its work, or marks the row due again afterwards.
     */
    public void rearm(UUID tenantId, String kind, String next) {
        jdbc.sql("SELECT kind FROM platform.chat_pending_work WHERE tenant_id = :tenant AND kind = :kind "
                        + "FOR NO KEY UPDATE")
                .param("tenant", tenantId).param("kind", kind).query(String.class).list();
        jdbc.sql("UPDATE platform.chat_pending_work SET due_at = (SELECT CASE WHEN n.at IS NOT NULL "
                        + "THEN greatest(n.at, clock_timestamp()) END FROM (" + next + ") AS n(at)) "
                        + "WHERE tenant_id = :tenant AND kind = :kind")
                .param("tenant", tenantId).param("kind", kind).update();
    }
}
