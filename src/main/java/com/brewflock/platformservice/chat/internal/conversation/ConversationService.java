package com.brewflock.platformservice.chat.internal.conversation;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.ChatScope.Staff;
import com.brewflock.platformservice.chat.internal.ChatScope.Visitor;
import com.brewflock.platformservice.chat.internal.events.Outbox;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Conversations: opened by their customer, read by the customer and the workspace's staff. */
@Service
public class ConversationService {

    private static final int MAX_OPEN = 5;

    /** What a customer sees. */
    public record Conversation(UUID id, UUID workspaceId, UUID inboxId, String lifecycle, String handlingState,
                               String subject, long lastMessageSeq, Instant lastMessageAt, Instant createdAt,
                               Instant closedAt, String closeReason, Long myLastReadSeq, long version) {
    }

    public record Customer(UUID contactId, String displayName) {
    }

    /** What staff see: the same, with who is chatting and who has it. */
    public record StaffConversation(UUID id, UUID workspaceId, UUID inboxId, String lifecycle, String handlingState,
                                    String subject, long lastMessageSeq, Instant lastMessageAt, Instant createdAt,
                                    Instant closedAt, String closeReason, Long myLastReadSeq, long version,
                                    Customer customer, UUID assignedAgentUserId) {

        Conversation forCustomer() {
            return new Conversation(id, workspaceId, inboxId, lifecycle, handlingState, subject, lastMessageSeq,
                    lastMessageAt, createdAt, closedAt, closeReason, myLastReadSeq, version);
        }
    }

    /** {@code created} is false when an earlier request had already made it. */
    public record Result<T>(T value, boolean created) {
    }

    /** Who is acting: a customer by contact, or a member of staff by user. */
    record Caller(UUID tenantId, UUID workspaceId, UUID contactId, UUID userId) {

        static Caller of(Visitor visitor) {
            return new Caller(visitor.tenantId(), visitor.workspaceId(), visitor.contactId(), null);
        }

        static Caller of(Staff staff) {
            return new Caller(staff.tenantId(), staff.workspaceId(), null, staff.userId());
        }

        boolean customer() {
            return contactId != null;
        }

        /** The participant column that names this caller, and its value. */
        String column() {
            return customer() ? "contact_id" : "user_id";
        }

        UUID id() {
            return customer() ? contactId : userId;
        }
    }

    private record Replay(UUID conversationId, byte[] hash) {
    }

    private final ChatScope scope;
    private final Outbox outbox;
    private final JdbcClient jdbc;

    ConversationService(ChatScope scope, Outbox outbox, JdbcClient jdbc) {
        this.scope = scope;
        this.outbox = outbox;
        this.jdbc = jdbc;
    }

    /** Opens a conversation with its first message and queues it, all or nothing. */
    public Result<Conversation> create(String session, String origin, UUID clientMessageId, String body,
                                       String subject) {
        return scope.customer(session, origin, visitor -> {
            byte[] hash = MessageService.hash(body);
            Caller caller = Caller.of(visitor);
            UUID tenantId = visitor.tenantId();
            // Serialises this contact's creates: neither the replay check nor the limit below can be raced
            jdbc.sql("SELECT id FROM platform.chat_contact WHERE tenant_id = :tenant AND id = :id "
                            + "FOR NO KEY UPDATE")
                    .param("tenant", tenantId).param("id", visitor.contactId()).query(UUID.class).single();
            var replay = jdbc.sql("SELECT c.id, m.request_hash FROM platform.chat_conversation c "
                            + "JOIN platform.chat_message m ON m.tenant_id = c.tenant_id "
                            + "AND m.conversation_id = c.id AND m.conversation_seq = 1 "
                            + "WHERE c.tenant_id = :tenant AND c.contact_id = :contact "
                            + "AND m.client_message_id = :client")
                    .param("tenant", tenantId).param("contact", visitor.contactId()).param("client", clientMessageId)
                    .query((rs, i) -> new Replay(rs.getObject("id", UUID.class), rs.getBytes("request_hash")))
                    .optional();
            if (replay.isPresent()) {
                MessageService.requireSame(replay.get().hash(), hash);
                return new Result<>(require(caller, replay.get().conversationId()).forCustomer(), false);
            }
            long open = jdbc.sql("SELECT count(*) FROM platform.chat_conversation WHERE tenant_id = :tenant "
                            + "AND contact_id = :contact AND lifecycle = 'OPEN'")
                    .param("tenant", tenantId).param("contact", visitor.contactId()).query(Long.class).single();
            if (open >= MAX_OPEN) {
                throw ChatError.TOO_MANY_OPEN_CONVERSATIONS.refuse();
            }

            UUID id = jdbc.sql("INSERT INTO platform.chat_conversation (tenant_id, workspace_id, inbox_id, "
                            + "contact_id, handling_state, subject, last_message_seq) "
                            + "VALUES (:tenant, :workspace, :inbox, :contact, 'QUEUED', :subject, 1) RETURNING id")
                    .param("tenant", tenantId).param("workspace", visitor.workspaceId())
                    .param("inbox", visitor.inboxId()).param("contact", visitor.contactId())
                    .param("subject", subject).query(UUID.class).single();
            UUID participant = jdbc.sql("INSERT INTO platform.chat_participant "
                            + "(tenant_id, workspace_id, conversation_id, participant_type, contact_id) "
                            + "VALUES (:tenant, :workspace, :conversation, 'CUSTOMER', :contact) RETURNING id")
                    .param("tenant", tenantId).param("workspace", visitor.workspaceId()).param("conversation", id)
                    .param("contact", visitor.contactId()).query(UUID.class).single();
            UUID message = MessageService.insert(jdbc, caller, id, participant, 1, clientMessageId, hash, body);
            UUID entry = jdbc.sql("INSERT INTO platform.chat_queue_entry "
                            + "(tenant_id, workspace_id, inbox_id, conversation_id) "
                            + "VALUES (:tenant, :workspace, :inbox, :conversation) RETURNING id")
                    .param("tenant", tenantId).param("workspace", visitor.workspaceId())
                    .param("inbox", visitor.inboxId()).param("conversation", id).query(UUID.class).single();
            outbox.add(tenantId, id, "conversation.created", entry, null, null);
            outbox.add(tenantId, id, "queue.entry.created", entry, null, null);
            outbox.add(tenantId, id, "message.created", null, message, 1L);
            var created = require(caller, id).forCustomer();
            outbox.due(tenantId, "DISPATCH", "OUTBOX");
            return new Result<>(created, true);
        });
    }

    public List<Conversation> list(String session, String origin, int limit, UUID beforeId) {
        return scope.customer(session, origin, visitor ->
                find(Caller.of(visitor), Map.of(), false, limit, beforeId).stream()
                        .map(StaffConversation::forCustomer).toList());
    }

    public Conversation get(String session, String origin, UUID conversationId) {
        return scope.customer(session, origin,
                visitor -> require(Caller.of(visitor), conversationId).forCustomer());
    }

    public List<StaffConversation> listForSupervisor(Jwt token, UUID tenantId, UUID workspaceId, String lifecycle,
                                                     UUID inboxId, int limit, UUID beforeId) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_SUPERVISE), staff -> {
            var filters = new HashMap<String, Object>();
            if (lifecycle != null) {
                filters.put("lifecycle", lifecycle);
            }
            if (inboxId != null) {
                filters.put("inbox_id", inboxId);
            }
            return find(Caller.of(staff), filters, false, limit, beforeId);
        });
    }

    /** What the caller has accepted and not yet given up, in workspaces where they still handle chats. */
    public List<StaffConversation> listAssignedToMe(Jwt token, UUID tenantId) {
        return scope.agent(token, tenantId, userId -> {
            jdbc.sql("SELECT user_id FROM platform.chat_agent WHERE tenant_id = :tenant AND user_id = :user")
                    .param("tenant", tenantId).param("user", userId).query(UUID.class).optional()
                    .orElseThrow(ChatError.NOT_FOUND::refuse);
            var workspaces = jdbc.sql("SELECT DISTINCT workspace_id FROM platform.chat_assignment "
                            + "WHERE tenant_id = :tenant AND agent_user_id = :user AND status = 'ACTIVE'")
                    .param("tenant", tenantId).param("user", userId).query(UUID.class).list();
            // Capacity bounds what one agent holds, so there is nothing to page
            return workspaces.stream()
                    .filter(workspaceId -> scope.handles(tenantId, userId, workspaceId))
                    .flatMap(workspaceId -> find(new Caller(tenantId, workspaceId, null, userId),
                            Map.of(), true, 100, null).stream())
                    .sorted(Comparator.comparing(StaffConversation::lastMessageAt).reversed())
                    .toList();
        });
    }

    public StaffConversation getForStaff(Jwt token, UUID tenantId, UUID workspaceId, UUID conversationId) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_AGENT),
                staff -> require(Caller.of(staff), conversationId));
    }

    /** The conversation if it is in the caller's workspace and, for a customer, theirs. */
    StaffConversation require(Caller caller, UUID conversationId) {
        return find(caller, Map.of("id", conversationId), false, 1, null).stream().findFirst()
                .orElseThrow(ChatError.NOT_FOUND::refuse);
    }

    // Newest last message first, keyset. Filter keys are column names written in this class, never input
    private List<StaffConversation> find(Caller caller, Map<String, Object> filters, boolean mine, int limit,
                                         UUID beforeId) {
        var params = new HashMap<String, Object>();
        params.put("tenant", caller.tenantId());
        params.put("workspace", caller.workspaceId());
        params.put("me", caller.id());
        params.put("limit", limit);
        var where = new StringBuilder(" WHERE c.tenant_id = :tenant AND c.workspace_id = :workspace");
        if (caller.customer()) {
            where.append(" AND c.contact_id = :me");
        }
        if (mine) {
            where.append(" AND a.agent_user_id = :me");
        }
        filters.forEach((column, value) -> {
            where.append(" AND c.").append(column).append(" = :").append(column);
            params.put(column, value);
        });
        if (beforeId != null) {
            where.append(" AND (c.last_message_at, c.id) < (SELECT b.last_message_at, b.id "
                    + "FROM platform.chat_conversation b WHERE b.tenant_id = :tenant AND b.id = :before)");
            params.put("before", beforeId);
        }
        return jdbc.sql("SELECT c.*, k.display_name, a.agent_user_id, r.last_read_seq "
                        + "FROM platform.chat_conversation c "
                        + "JOIN platform.chat_contact k ON k.tenant_id = c.tenant_id AND k.id = c.contact_id "
                        + "LEFT JOIN platform.chat_assignment a ON a.tenant_id = c.tenant_id "
                        + "AND a.conversation_id = c.id AND a.status = 'ACTIVE' "
                        + "LEFT JOIN platform.chat_participant p ON p.tenant_id = c.tenant_id "
                        + "AND p.conversation_id = c.id AND p." + caller.column() + " = :me "
                        + "LEFT JOIN platform.chat_read_cursor r ON r.tenant_id = c.tenant_id "
                        + "AND r.conversation_id = c.id AND r.participant_id = p.id"
                        + where + " ORDER BY c.last_message_at DESC, c.id DESC LIMIT :limit")
                .params(params).query((rs, i) -> conversation(rs)).list();
    }

    private static StaffConversation conversation(ResultSet rs) throws SQLException {
        return new StaffConversation(rs.getObject("id", UUID.class), rs.getObject("workspace_id", UUID.class),
                rs.getObject("inbox_id", UUID.class), rs.getString("lifecycle"), rs.getString("handling_state"),
                rs.getString("subject"), rs.getLong("last_message_seq"), instant(rs, "last_message_at"),
                instant(rs, "created_at"), instant(rs, "closed_at"), rs.getString("close_reason"),
                rs.getObject("last_read_seq", Long.class), rs.getLong("version"),
                new Customer(rs.getObject("contact_id", UUID.class), rs.getString("display_name")),
                rs.getObject("agent_user_id", UUID.class));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
