package com.brewflock.platformservice.chat.internal.conversation;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.Secrets;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.Caller;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.Result;
import com.brewflock.platformservice.chat.internal.events.Outbox;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Messages, their history and each participant's read cursor. */
@Service
public class MessageService {

    private static final int MAX_BYTES = 8192;

    private static final String SELECT = "SELECT m.*, p.participant_type FROM platform.chat_message m "
            + "JOIN platform.chat_participant p ON p.tenant_id = m.tenant_id AND p.id = m.participant_id "
            + "WHERE m.tenant_id = :tenant AND m.conversation_id = :conversation ";

    public record Message(UUID id, UUID conversationId, long seq, String senderType, UUID participantId,
                          UUID clientMessageId, String body, Instant createdAt) {
    }

    /** {@code items} in ascending seq; {@code hasMore} refers to the direction asked for. */
    public record MessagePage(List<Message> items, long lastMessageSeq, boolean hasMore) {
    }

    public record ReadCursor(UUID conversationId, long lastReadSeq) {
    }

    public record DeliveredCursor(UUID conversationId, long lastDeliveredSeq) {
    }

    private record Locked(String lifecycle, long lastMessageSeq) {
    }

    private final ChatScope scope;
    private final ConversationService conversations;
    private final Outbox outbox;
    private final JdbcClient jdbc;

    MessageService(ChatScope scope, ConversationService conversations, Outbox outbox, JdbcClient jdbc) {
        this.scope = scope;
        this.conversations = conversations;
        this.outbox = outbox;
        this.jdbc = jdbc;
    }

    public Result<Message> send(String session, String origin, UUID conversationId, UUID clientMessageId,
                                String body) {
        return scope.customer(session, origin,
                visitor -> send(Caller.of(visitor), conversationId, clientMessageId, body));
    }

    public Result<Message> sendAsAgent(Jwt token, UUID tenantId, UUID workspaceId, UUID conversationId,
                                       UUID clientMessageId, String body) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_AGENT),
                staff -> send(Caller.of(staff), conversationId, clientMessageId, body));
    }

    public MessagePage history(String session, String origin, UUID conversationId, Long beforeSeq, Long afterSeq,
                               int limit) {
        return scope.customer(session, origin, visitor -> {
            Caller caller = Caller.of(visitor);
            long last = conversations.require(caller, conversationId).lastMessageSeq();
            return page(caller, last, conversationId, beforeSeq, afterSeq, limit);
        });
    }

    /** For supervisors, and for agents who have or had the conversation; to others it does not exist. */
    public MessagePage historyForStaff(Jwt token, UUID tenantId, UUID workspaceId, UUID conversationId,
                                       Long beforeSeq, Long afterSeq, int limit) {
        var readers = Set.of(Permissions.CHAT_AGENT, Permissions.CHAT_SUPERVISE);
        return scope.staff(token, tenantId, workspaceId, readers, staff -> {
            Caller caller = Caller.of(staff);
            long last = conversations.require(caller, conversationId).lastMessageSeq();
            if (!staff.may(Permissions.CHAT_SUPERVISE) && participant(caller, conversationId).isEmpty()) {
                throw ChatError.NOT_FOUND.refuse();
            }
            return page(caller, last, conversationId, beforeSeq, afterSeq, limit);
        });
    }

    public ReadCursor read(String session, String origin, UUID conversationId, long lastReadSeq) {
        return scope.customer(session, origin,
                visitor -> read(Caller.of(visitor), conversationId, lastReadSeq));
    }

    public ReadCursor readAsAgent(Jwt token, UUID tenantId, UUID workspaceId, UUID conversationId,
                                  long lastReadSeq) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_AGENT),
                staff -> read(Caller.of(staff), conversationId, lastReadSeq));
    }

    public DeliveredCursor delivered(String session, String origin, UUID conversationId, long lastDeliveredSeq) {
        return scope.customer(session, origin,
                visitor -> delivered(Caller.of(visitor), conversationId, lastDeliveredSeq));
    }

    public DeliveredCursor deliveredAsAgent(Jwt token, UUID tenantId, UUID workspaceId, UUID conversationId,
                                            long lastDeliveredSeq) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_AGENT),
                staff -> delivered(Caller.of(staff), conversationId, lastDeliveredSeq));
    }

    // Authorised, then the conversation locked: seq has no gaps and no duplicates, and replays are seen
    private Result<Message> send(Caller caller, UUID conversationId, UUID clientMessageId, String body) {
        byte[] hash = hash(body);
        conversations.require(caller, conversationId);
        Locked conversation = jdbc.sql("SELECT lifecycle, last_message_seq FROM platform.chat_conversation "
                        + "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                .param("tenant", caller.tenantId()).param("id", conversationId)
                .query((rs, i) -> new Locked(rs.getString("lifecycle"), rs.getLong("last_message_seq"))).single();
        // A participant row exists for the customer, and for an agent once they have accepted
        UUID participant = participant(caller, conversationId).orElseThrow(ChatError.NOT_ASSIGNED::refuse);

        var earlier = jdbc.sql(SELECT + "AND m.participant_id = :participant AND m.client_message_id = :client")
                .param("tenant", caller.tenantId()).param("conversation", conversationId)
                .param("participant", participant).param("client", clientMessageId)
                .query((rs, i) -> {
                    requireSame(rs.getBytes("request_hash"), hash);
                    return message(rs);
                }).optional();
        if (earlier.isPresent()) {
            return new Result<>(earlier.get(), false);
        }
        if (!"OPEN".equals(conversation.lifecycle())) {
            throw ChatError.CONVERSATION_CLOSED.refuse();
        }
        if (!caller.customer() && !assigned(caller, conversationId)) {
            throw ChatError.NOT_ASSIGNED.refuse();
        }
        long seq = conversation.lastMessageSeq() + 1;
        UUID id = insert(jdbc, caller, conversationId, participant, seq, clientMessageId, hash, body);
        jdbc.sql("UPDATE platform.chat_conversation SET last_message_seq = :seq, "
                        + "last_message_at = clock_timestamp(), version = version + 1 "
                        + "WHERE tenant_id = :tenant AND id = :id")
                .param("seq", seq).param("tenant", caller.tenantId()).param("id", conversationId).update();
        outbox.add(caller.tenantId(), conversationId, "message.created", null, id, seq);
        Message sent = jdbc.sql(SELECT + "AND m.id = :id").param("tenant", caller.tenantId())
                .param("conversation", conversationId).param("id", id).query((rs, i) -> message(rs)).single();
        outbox.due(caller.tenantId(), "OUTBOX");
        return new Result<>(sent, true);
    }

    static UUID insert(JdbcClient jdbc, Caller caller, UUID conversationId, UUID participantId, long seq,
                       UUID clientMessageId, byte[] hash, String body) {
        return jdbc.sql("INSERT INTO platform.chat_message (tenant_id, workspace_id, conversation_id, "
                        + "participant_id, conversation_seq, client_message_id, request_hash, body, created_at) "
                        + "VALUES (:tenant, :workspace, :conversation, :participant, :seq, :client, :hash, :body, "
                        + "clock_timestamp()) RETURNING id")
                .param("tenant", caller.tenantId()).param("workspace", caller.workspaceId())
                .param("conversation", conversationId).param("participant", participantId).param("seq", seq)
                .param("client", clientMessageId).param("hash", hash).param("body", body)
                .query(UUID.class).single();
    }

    /** What identifies a request: the same id with another body is a mistake, not a retry. */
    static byte[] hash(String body) {
        if (body.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw ChatError.MESSAGE_TOO_LARGE.refuse();
        }
        return Secrets.sha256("TEXT\n" + body);
    }

    static void requireSame(byte[] earlier, byte[] hash) {
        if (!MessageDigest.isEqual(earlier, hash)) {
            throw ChatError.IDEMPOTENCY_CONFLICT.refuse();
        }
    }

    // Bounded by the seq read with the conversation, so that items and lastMessageSeq always agree
    private MessagePage page(Caller caller, long last, UUID conversationId, Long beforeSeq, Long afterSeq,
                             int limit) {
        boolean forward = afterSeq != null;
        List<Message> found = jdbc.sql(SELECT + "AND m.conversation_seq > :after AND m.conversation_seq <= :to "
                        + "ORDER BY m.conversation_seq " + (forward ? "ASC" : "DESC") + " LIMIT :limit")
                .param("tenant", caller.tenantId()).param("conversation", conversationId)
                .param("after", forward ? afterSeq : 0L)
                .param("to", beforeSeq == null ? last : Math.min(last, beforeSeq - 1))
                .param("limit", limit + 1).query((rs, i) -> message(rs)).list();
        boolean more = found.size() > limit;
        var items = more ? found.subList(0, limit) : found;
        return new MessagePage(forward ? List.copyOf(items) : List.copyOf(items).reversed(), last, more);
    }

    // Never goes back. No conversation lock: the seq only grows
    private ReadCursor read(Caller caller, UUID conversationId, long lastReadSeq) {
        return new ReadCursor(conversationId, move(caller, conversationId, lastReadSeq, true).read());
    }

    private DeliveredCursor delivered(Caller caller, UUID conversationId, long lastDeliveredSeq) {
        return new DeliveredCursor(conversationId, move(caller, conversationId, lastDeliveredSeq, false).delivered());
    }

    private record Cursors(long read, long delivered) {
    }

    // A read counts as delivered. The cursor row is locked first so that "moved forward" is what this call
    // did; a first call racing another for a new row may announce twice, which only repeats a receipt
    private Cursors move(Caller caller, UUID conversationId, long seq, boolean read) {
        long last = conversations.require(caller, conversationId).lastMessageSeq();
        UUID participant = participant(caller, conversationId).orElseThrow(ChatError.NOT_FOUND::refuse);
        if (seq > last) {
            throw ChatError.CURSOR_OUT_OF_RANGE.refuse();
        }
        Cursors before = jdbc.sql("SELECT last_read_seq, last_delivered_seq FROM platform.chat_read_cursor "
                        + "WHERE tenant_id = :tenant AND conversation_id = :conversation "
                        + "AND participant_id = :participant FOR NO KEY UPDATE")
                .param("tenant", caller.tenantId()).param("conversation", conversationId)
                .param("participant", participant)
                .query((rs, i) -> new Cursors(rs.getLong(1), rs.getLong(2))).optional().orElse(new Cursors(0, 0));
        Cursors after = jdbc.sql("INSERT INTO platform.chat_read_cursor AS r "
                        + "(tenant_id, workspace_id, conversation_id, participant_id, last_read_seq, "
                        + "last_delivered_seq) "
                        + "VALUES (:tenant, :workspace, :conversation, :participant, :read, :delivered) "
                        + "ON CONFLICT (tenant_id, conversation_id, participant_id) DO UPDATE "
                        + "SET last_read_seq = GREATEST(r.last_read_seq, excluded.last_read_seq), "
                        + "last_delivered_seq = GREATEST(r.last_delivered_seq, excluded.last_delivered_seq, "
                        + "r.last_read_seq, excluded.last_read_seq), "
                        + "last_read_at = CASE WHEN :touch THEN now() ELSE r.last_read_at END "
                        + "RETURNING last_read_seq, last_delivered_seq")
                .param("tenant", caller.tenantId()).param("workspace", caller.workspaceId())
                .param("conversation", conversationId).param("participant", participant)
                .param("read", read ? seq : 0L).param("delivered", seq).param("touch", read)
                .query((rs, i) -> new Cursors(rs.getLong(1), rs.getLong(2))).single();
        String by = caller.customer() ? "customer" : "agent";
        if (read && after.read() > before.read()) {
            outbox.receipt(caller.tenantId(), conversationId, "read", by, after.read());
            outbox.due(caller.tenantId(), "OUTBOX");
        } else if (!read && after.delivered() > before.delivered()) {
            outbox.receipt(caller.tenantId(), conversationId, "delivered", by, after.delivered());
            outbox.due(caller.tenantId(), "OUTBOX");
        }
        return after;
    }

    private Optional<UUID> participant(Caller caller, UUID conversationId) {
        return jdbc.sql("SELECT id FROM platform.chat_participant WHERE tenant_id = :tenant "
                        + "AND conversation_id = :conversation AND " + caller.column() + " = :me")
                .param("tenant", caller.tenantId()).param("conversation", conversationId).param("me", caller.id())
                .query(UUID.class).optional();
    }

    private boolean assigned(Caller caller, UUID conversationId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM platform.chat_assignment WHERE tenant_id = :tenant "
                        + "AND conversation_id = :conversation AND agent_user_id = :user AND status = 'ACTIVE')")
                .param("tenant", caller.tenantId()).param("conversation", conversationId)
                .param("user", caller.userId()).query(Boolean.class).single();
    }

    private static Message message(ResultSet rs) throws SQLException {
        return new Message(rs.getObject("id", UUID.class), rs.getObject("conversation_id", UUID.class),
                rs.getLong("conversation_seq"), rs.getString("participant_type"),
                rs.getObject("participant_id", UUID.class), rs.getObject("client_message_id", UUID.class),
                rs.getString("body"), ConversationService.instant(rs, "created_at"));
    }
}
