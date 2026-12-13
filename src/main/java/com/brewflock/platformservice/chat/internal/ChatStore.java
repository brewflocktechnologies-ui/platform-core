package com.brewflock.platformservice.chat.internal;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Every SQL statement of the chat module. Runs on the caller's transaction, which must already have
 * applied the tenant session. Statements also filter on tenant_id; row-level security is the backstop.
 * Updates to chat_conversation never touch {@code version}: that column belongs to allocation's entity.
 */
@Repository
class ChatStore {
    private static final String ACTOR = "chat-service";
    private static final String TENANT_PARAM = "tenant";
    private static final String ACTOR_PARAM = "actor";
    private static final String INBOX_PARAM = "inbox";
    private static final String AGENT_PARAM = "agent";
    private static final String LIMIT_PARAM = "limit";
    private static final String CONVERSATION_PARAM = "conversation";

    private final JdbcClient jdbc;

    ChatStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Inbox(UUID workspaceId, UUID channelId) {}

    record Conversation(UUID id, UUID inboxId, UUID contactId, String contactName, String status,
                        String assignmentStatus, UUID assignedAgentId, long lastSequence, Instant createdAt) {}

    record Message(UUID id, long sequenceNo, UUID clientMessageId, String senderType, UUID senderId,
                   String visibility, String content, Instant createdAt) {}

    record Agent(UUID id, String availability, int activeCount, int maxActive) {}

    record OutboxRow(UUID id, String eventType, String payload, int attempts) {}

    private static final RowMapper<Conversation> CONVERSATION = (rs, i) -> new Conversation(
            uuid(rs, "id"), uuid(rs, "inbox_id"), uuid(rs, "contact_id"), rs.getString("display_name"),
            rs.getString("status"), rs.getString("assignment_status"), uuid(rs, "assigned_agent_id"),
            rs.getLong("last_sequence"), instant(rs, "created_at"));

    private static final RowMapper<Message> MESSAGE = (rs, i) -> new Message(
            uuid(rs, "id"), rs.getLong("sequence_no"), uuid(rs, "client_message_id"), rs.getString("sender_type"),
            uuid(rs, "sender_id"), rs.getString("visibility"), rs.getString("content"), instant(rs, "created_at"));

    private static final String SELECT_CONVERSATION = """
            select c.id, c.inbox_id, c.contact_id, ct.display_name, c.status, c.assignment_status,
                   c.assigned_agent_id, c.last_sequence, c.created_at
            from platform.chat_conversation c
            join platform.chat_contact ct on ct.id = c.contact_id and ct.tenant_id = c.tenant_id
            where c.tenant_id = :tenant
            """;

    // ---- tenants (no row-level security on platform.tenant) ----

    List<UUID> activeTenants() {
        return jdbc.sql("select id from platform.tenant where status = 'ACTIVE'").query(UUID.class).list();
    }

    // ---- visitor ----

    Optional<Inbox> findInbox(UUID tenant, UUID inbox) {
        return jdbc.sql("""
                        select workspace_id, channel_id from platform.chat_inbox
                        where tenant_id = :tenant and id = :id and enabled and channel_id is not null""")
                .param(TENANT_PARAM, tenant).param("id", inbox)
                .query((rs, i) -> new Inbox(uuid(rs, "workspace_id"), uuid(rs, "channel_id"))).optional();
    }

    UUID insertContact(UUID tenant, String displayName) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into platform.chat_contact (id, tenant_id, display_name, created_by, updated_by)
                        values (:id, :tenant, :name, :actor, :actor)""")
                .param("id", id).param(TENANT_PARAM, tenant).param("name", displayName).param(ACTOR_PARAM, ACTOR).update();
        return id;
    }

    void insertVisitorSession(UUID tenant, UUID contact, UUID channel, String tokenHash, Instant expiresAt) {
        jdbc.sql("""
                        insert into platform.chat_visitor_session
                          (tenant_id, contact_id, channel_id, token_hash, expires_at, created_by, updated_by)
                        values (:tenant, :contact, :channel, :hash, :expires, :actor, :actor)""")
                .param(TENANT_PARAM, tenant).param("contact", contact).param("channel", channel)
                .param("hash", tokenHash).param("expires", Timestamp.from(expiresAt)).param(ACTOR_PARAM, ACTOR).update();
    }

    Optional<UUID> findVisitorContact(UUID tenant, String tokenHash) {
        return jdbc.sql("""
                        select contact_id from platform.chat_visitor_session
                        where tenant_id = :tenant and token_hash = :hash and revoked_at is null and expires_at > now()""")
                .param(TENANT_PARAM, tenant).param("hash", tokenHash).query(UUID.class).optional();
    }

    // ---- conversations ----

    UUID insertConversation(UUID tenant, Inbox inbox, UUID inboxId, UUID contact) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into platform.chat_conversation
                          (id, tenant_id, workspace_id, channel_id, inbox_id, contact_id, assignment_status, created_by, updated_by)
                        values (:id, :tenant, :workspace, :channel, :inbox, :contact, 'QUEUED', :actor, :actor)""")
                .param("id", id).param(TENANT_PARAM, tenant).param("workspace", inbox.workspaceId())
                .param("channel", inbox.channelId()).param(INBOX_PARAM, inboxId).param("contact", contact)
                .param(ACTOR_PARAM, ACTOR).update();
        return id;
    }

    Optional<Conversation> findConversation(UUID tenant, UUID id) {
        return jdbc.sql(SELECT_CONVERSATION + " and c.id = :id")
                .param(TENANT_PARAM, tenant).param("id", id).query(CONVERSATION).optional();
    }

    /** Locks the conversation row, so messages and state changes of one conversation run one after another. */
    Optional<Conversation> lockConversation(UUID tenant, UUID id) {
        return jdbc.sql(SELECT_CONVERSATION + " and c.id = :id for update of c")
                .param(TENANT_PARAM, tenant).param("id", id).query(CONVERSATION).optional();
    }

    /** True if this transaction now holds the row; false if another one does. Never waits. */
    boolean tryLockConversation(UUID tenant, UUID id) {
        return jdbc.sql("select id from platform.chat_conversation where tenant_id = :tenant and id = :id for update skip locked")
                .param(TENANT_PARAM, tenant).param("id", id).query(UUID.class).optional().isPresent();
    }

    void markResolved(UUID tenant, UUID id) {
        jdbc.sql("""
                        update platform.chat_conversation set status = 'RESOLVED', last_activity_at = now(), updated_by = :actor
                        where tenant_id = :tenant and id = :id""")
                .param(TENANT_PARAM, tenant).param("id", id).param(ACTOR_PARAM, ACTOR).update();
    }

    List<Conversation> findAssignedTo(UUID tenant, UUID agent, int limit) {
        return jdbc.sql(SELECT_CONVERSATION + " and c.assigned_agent_id = :agent order by c.created_at limit :limit")
                .param(TENANT_PARAM, tenant).param(AGENT_PARAM, agent).param(LIMIT_PARAM, limit).query(CONVERSATION).list();
    }

    /** Waiting conversations of the inboxes this agent belongs to, in the order they are routed. */
    List<Conversation> findWaitingFor(UUID tenant, UUID agent, int limit) {
        return jdbc.sql("""
                        select c.id, c.inbox_id, c.contact_id, ct.display_name, c.status, c.assignment_status,
                               c.assigned_agent_id, c.last_sequence, c.created_at
                        from platform.chat_queue_entry e
                        join platform.chat_conversation c on c.id = e.conversation_id and c.tenant_id = e.tenant_id
                        join platform.chat_contact ct on ct.id = c.contact_id and ct.tenant_id = c.tenant_id
                        join platform.chat_inbox_agent ia on ia.inbox_id = c.inbox_id and ia.tenant_id = c.tenant_id
                        where e.tenant_id = :tenant and ia.agent_id = :agent and e.state = 'WAITING'
                        order by e.priority desc, e.enqueued_at limit :limit""")
                .param(TENANT_PARAM, tenant).param(AGENT_PARAM, agent).param(LIMIT_PARAM, limit).query(CONVERSATION).list();
    }

    // ---- queue ----

    Optional<UUID> findQueue(UUID tenant, UUID inbox) {
        return jdbc.sql("""
                        select id from platform.chat_queue
                        where tenant_id = :tenant and inbox_id = :inbox and enabled order by created_at limit 1""")
                .param(TENANT_PARAM, tenant).param(INBOX_PARAM, inbox).query(UUID.class).optional();
    }

    void enqueue(UUID tenant, UUID queue, UUID conversation) {
        jdbc.sql("""
                        insert into platform.chat_queue_entry (tenant_id, queue_id, conversation_id, created_by, updated_by)
                        values (:tenant, :queue, :conversation, :actor, :actor)
                        on conflict (tenant_id, conversation_id) where state in ('WAITING','RESERVED') do nothing""")
                .param(TENANT_PARAM, tenant).param("queue", queue).param(CONVERSATION_PARAM, conversation)
                .param(ACTOR_PARAM, ACTOR).update();
    }

    /** Closes the conversation's waiting or reserved entry, if it has one. */
    void closeQueueEntry(UUID tenant, UUID conversation, String state) {
        jdbc.sql("""
                        update platform.chat_queue_entry set state = :state, reserved_until = null, updated_by = :actor
                        where tenant_id = :tenant and conversation_id = :conversation and state in ('WAITING','RESERVED')""")
                .param(TENANT_PARAM, tenant).param(CONVERSATION_PARAM, conversation).param("state", state)
                .param(ACTOR_PARAM, ACTOR).update();
    }

    int releaseExpiredReservations(UUID tenant) {
        return jdbc.sql("""
                        update platform.chat_queue_entry set state = 'WAITING', reserved_until = null, updated_by = :actor
                        where tenant_id = :tenant and state = 'RESERVED' and (reserved_until is null or reserved_until < now())""")
                .param(TENANT_PARAM, tenant).param(ACTOR_PARAM, ACTOR).update();
    }

    /** Conversations to route automatically: highest priority first, then longest waiting. MANUAL queues are left alone. */
    List<UUID> findRoutable(UUID tenant, int limit) {
        return jdbc.sql("""
                        select e.conversation_id from platform.chat_queue_entry e
                        join platform.chat_queue q on q.id = e.queue_id and q.tenant_id = e.tenant_id
                        where e.tenant_id = :tenant and e.state = 'WAITING' and q.enabled and q.strategy <> 'MANUAL'
                          and exists (select 1 from platform.chat_inbox_agent ia
                                      join platform.chat_agent_profile a on a.id = ia.agent_id and a.tenant_id = ia.tenant_id
                                      where ia.tenant_id = e.tenant_id and ia.inbox_id = q.inbox_id
                                        and a.availability = 'ONLINE' and a.active_count < a.max_active)
                        order by e.priority desc, e.enqueued_at limit :limit""")
                .param(TENANT_PARAM, tenant).param(LIMIT_PARAM, limit).query(UUID.class).list();
    }

    // ---- messages ----

    Optional<Message> findByClientId(UUID tenant, UUID conversation, UUID clientMessageId) {
        return jdbc.sql("""
                        select * from platform.chat_message
                        where tenant_id = :tenant and conversation_id = :conversation and client_message_id = :client""")
                .param(TENANT_PARAM, tenant).param(CONVERSATION_PARAM, conversation).param("client", clientMessageId)
                .query(MESSAGE).optional();
    }

    /** Stores the next message of a conversation. The caller holds the conversation row lock. */
    Message insertMessage(UUID tenant, Conversation conversation, UUID clientMessageId, String senderType,
                          UUID senderId, String visibility, String content) {
        long sequence = Objects.requireNonNull(jdbc.sql("""
                        update platform.chat_conversation
                        set last_sequence = last_sequence + 1, last_activity_at = now(), updated_by = :actor
                        where tenant_id = :tenant and id = :id returning last_sequence""")
                .param(TENANT_PARAM, tenant).param("id", conversation.id()).param(ACTOR_PARAM, ACTOR)
                .query(Long.class).single());
        return jdbc.sql("""
                        insert into platform.chat_message
                          (tenant_id, conversation_id, sequence_no, client_message_id, sender_type, sender_id,
                           visibility, content, created_by, updated_by)
                        values (:tenant, :conversation, :sequence, :client, :senderType, :sender,
                                :visibility, :content, :actor, :actor)
                        returning *""")
                .param(TENANT_PARAM, tenant).param(CONVERSATION_PARAM, conversation.id()).param("sequence", sequence)
                .param("client", clientMessageId).param("senderType", senderType).param("sender", senderId)
                .param("visibility", visibility).param("content", content).param(ACTOR_PARAM, ACTOR)
                .query(MESSAGE).single();
    }

    List<Message> findMessages(UUID tenant, UUID conversation, long after, int limit, boolean publicOnly) {
        return jdbc.sql("""
                        select * from platform.chat_message
                        where tenant_id = :tenant and conversation_id = :conversation and sequence_no > :after
                          and (:publicOnly = false or visibility = 'PUBLIC') and deleted_at is null
                        order by sequence_no limit :limit""")
                .param(TENANT_PARAM, tenant).param(CONVERSATION_PARAM, conversation).param("after", after)
                .param("publicOnly", publicOnly).param(LIMIT_PARAM, limit).query(MESSAGE).list();
    }

    // ---- agents (read only; availability and capacity are changed by allocation) ----

    Optional<Agent> findAgent(UUID tenant, UUID agent) {
        return jdbc.sql("""
                        select id, availability, active_count, max_active from platform.chat_agent_profile
                        where tenant_id = :tenant and id = :id""")
                .param(TENANT_PARAM, tenant).param("id", agent)
                .query((rs, i) -> new Agent(uuid(rs, "id"), rs.getString("availability"),
                        rs.getInt("active_count"), rs.getInt("max_active"))).optional();
    }

    boolean isInboxMember(UUID tenant, UUID inbox, UUID agent) {
        return jdbc.sql("""
                        select count(*) from platform.chat_inbox_agent
                        where tenant_id = :tenant and inbox_id = :inbox and agent_id = :agent""")
                .param(TENANT_PARAM, tenant).param(INBOX_PARAM, inbox).param(AGENT_PARAM, agent).query(Long.class).single() > 0;
    }

    // ---- outbox ----

    void insertOutbox(UUID tenant, UUID eventId, String eventType, UUID aggregate, String payload) {
        jdbc.sql("""
                        insert into platform.chat_outbox_event (id, tenant_id, event_type, aggregate_id, payload, created_by, updated_by)
                        values (:id, :tenant, :type, :aggregate, cast(:payload as jsonb), :actor, :actor)""")
                .param("id", eventId).param(TENANT_PARAM, tenant).param("type", eventType)
                .param("aggregate", aggregate).param("payload", payload).param(ACTOR_PARAM, ACTOR).update();
    }

    /** Due events, locked until the transaction ends; rows another relay holds are skipped. */
    List<OutboxRow> lockPendingOutbox(UUID tenant, int limit) {
        return jdbc.sql("""
                        select id, event_type, payload::text as payload, attempts from platform.chat_outbox_event
                        where tenant_id = :tenant and published_at is null and next_attempt_at <= now()
                        order by created_at, id limit :limit for update skip locked""")
                .param(TENANT_PARAM, tenant).param(LIMIT_PARAM, limit)
                .query((rs, i) -> new OutboxRow(uuid(rs, "id"), rs.getString("event_type"),
                        rs.getString("payload"), rs.getInt("attempts"))).list();
    }

    void markPublished(UUID tenant, UUID id) {
        jdbc.sql("""
                        update platform.chat_outbox_event set published_at = now(), attempts = attempts + 1, updated_by = :actor
                        where tenant_id = :tenant and id = :id""")
                .param(TENANT_PARAM, tenant).param("id", id).param(ACTOR_PARAM, ACTOR).update();
    }

    void markPublishFailed(UUID tenant, UUID id, Instant nextAttempt) {
        jdbc.sql("""
                        update platform.chat_outbox_event set attempts = attempts + 1, next_attempt_at = :next, updated_by = :actor
                        where tenant_id = :tenant and id = :id""")
                .param(TENANT_PARAM, tenant).param("id", id).param("next", Timestamp.from(nextAttempt))
                .param(ACTOR_PARAM, ACTOR).update();
    }

    // ---- consumer checkpoints ----

    boolean isProcessed(UUID tenant, String consumer, UUID event) {
        return jdbc.sql("""
                        select count(*) from platform.chat_event_consumer_checkpoint
                        where tenant_id = :tenant and consumer_name = :consumer and event_id = :event""")
                .param(TENANT_PARAM, tenant).param("consumer", consumer).param("event", event)
                .query(Long.class).single() > 0;
    }

    void recordProcessed(UUID tenant, String consumer, UUID event) {
        jdbc.sql("""
                        insert into platform.chat_event_consumer_checkpoint (tenant_id, consumer_name, event_id, created_by, updated_by)
                        values (:tenant, :consumer, :event, :actor, :actor)
                        on conflict (tenant_id, consumer_name, event_id) do nothing""")
                .param(TENANT_PARAM, tenant).param("consumer", consumer).param("event", event).param(ACTOR_PARAM, ACTOR).update();
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
