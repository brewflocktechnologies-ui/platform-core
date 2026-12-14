package com.brewflock.platformservice.chat.internal.events;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * What a change leaves behind, in its own transaction: events to publish (chat_outbox) and notes that a
 * worker has something to do (chat_pending_work).
 */
@Component
public class Outbox {

    // The whole envelope of the contract, built from the conversation's row as this transaction left it.
    // agentUserId and assignmentId are those of the current offer or assignment. Ids only, never text
    private static final String INSERT = """
            INSERT INTO platform.chat_outbox
                (tenant_id, event_id, aggregate_type, aggregate_id, aggregate_version, event_type, payload)
            SELECT c.tenant_id, e.id, 'conversation', c.id, c.version, CAST(:type AS text), jsonb_build_object(
                'eventId', e.id, 'eventType', CAST(:type AS text), 'eventVersion', 1,
                'tenantId', c.tenant_id, 'workspaceId', c.workspace_id,
                'aggregate', jsonb_build_object('type', 'conversation', 'id', c.id, 'version', c.version),
                'occurredAt', to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                'correlationId', NULL,
                'data', jsonb_build_object('conversationId', c.id, 'inboxId', c.inbox_id, 'contactId', c.contact_id,
                    'agentUserId', a.agent_user_id, 'assignmentId', a.id,
                    'queueEntryId', CAST(:entry AS uuid), 'fromInboxId', NULL,
                    'messageId', CAST(:message AS uuid), 'seq', CAST(:seq AS bigint)))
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
        jdbc.sql(INSERT).param("tenant", tenantId).param("conversation", conversationId).param("type", type)
                .param("entry", queueEntryId).param("message", messageId).param("seq", seq).update();
    }

    /**
     * Must be the transaction's last statements, the kinds in the order DISPATCH, OFFER_EXPIRY, OUTBOX,
     * PRESENCE: the rows are shared by the whole tenant, so their locks are held as briefly as possible.
     */
    public void due(UUID tenantId, String... kinds) {
        for (String kind : kinds) {
            jdbc.sql("INSERT INTO platform.chat_pending_work (tenant_id, kind, due_at) "
                            + "VALUES (:tenant, :kind, now()) ON CONFLICT (tenant_id, kind) "
                            + "DO UPDATE SET due_at = LEAST(chat_pending_work.due_at, excluded.due_at)")
                    .param("tenant", tenantId).param("kind", kind).update();
        }
    }
}
