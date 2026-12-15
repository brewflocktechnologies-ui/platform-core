package com.brewflock.platformservice.chat.internal.assignment;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.ChatScope.Staff;
import com.brewflock.platformservice.chat.internal.events.Outbox;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** What an agent does with the queue: looks, claims, accepts and declines. */
@Service
public class AssignmentService {

    public record Assignment(UUID id, UUID workspaceId, UUID inboxId, UUID conversationId, UUID queueEntryId,
                             UUID agentUserId, String status, String source, Instant offeredAt,
                             Instant offerExpiresAt, Instant acceptedAt, Instant releasedAt, String subject,
                             String customerDisplayName) {
    }

    public record QueueEntry(UUID id, UUID conversationId, UUID inboxId, String status, Instant queuedAt,
                             int attemptCount, String subject, String customerDisplayName) {
    }

    private record Entry(UUID inboxId, UUID conversationId) {
    }

    private static final String SELECT = "SELECT a.*, e.inbox_id, c.subject, k.display_name "
            + "FROM platform.chat_assignment a "
            + "JOIN platform.chat_queue_entry e ON e.tenant_id = a.tenant_id AND e.id = a.queue_entry_id "
            + "JOIN platform.chat_conversation c ON c.tenant_id = a.tenant_id AND c.id = a.conversation_id "
            + "JOIN platform.chat_contact k ON k.tenant_id = c.tenant_id AND k.id = c.contact_id "
            + "WHERE a.tenant_id = :tenant ";

    private final ChatScope scope;
    private final AssignmentStore store;
    private final Outbox outbox;
    private final JdbcClient jdbc;

    AssignmentService(ChatScope scope, AssignmentStore store, Outbox outbox, JdbcClient jdbc) {
        this.scope = scope;
        this.store = store;
        this.outbox = outbox;
        this.jdbc = jdbc;
    }

    /** The caller's offers that can still be answered, in workspaces where they still handle chats. */
    public List<Assignment> offers(Jwt token, UUID tenantId) {
        return scope.agent(token, tenantId, userId -> {
            requireEnrolled(tenantId, userId);
            return jdbc.sql(SELECT + "AND a.agent_user_id = :user AND a.status = 'OFFERED' "
                            + "AND a.offer_expires_at > now() ORDER BY a.offered_at, a.id")
                    .param("tenant", tenantId).param("user", userId).query((rs, i) -> assignment(rs)).list()
                    .stream().filter(offer -> scope.handles(tenantId, userId, offer.workspaceId())).toList();
        });
    }

    public List<QueueEntry> queue(Jwt token, UUID tenantId, UUID workspaceId, UUID inboxId, int limit) {
        var readers = Set.of(Permissions.CHAT_AGENT, Permissions.CHAT_SUPERVISE);
        return scope.staff(token, tenantId, workspaceId, readers, staff -> {
            jdbc.sql("SELECT id FROM platform.chat_inbox WHERE tenant_id = :tenant AND workspace_id = :workspace "
                            + "AND id = :id")
                    .param("tenant", tenantId).param("workspace", workspaceId).param("id", inboxId)
                    .query(UUID.class).optional().orElseThrow(ChatError.NOT_FOUND::refuse);
            if (!staff.may(Permissions.CHAT_SUPERVISE) && !store.inInbox(tenantId, inboxId, staff.userId())) {
                throw ChatError.FORBIDDEN.refuse();
            }
            return jdbc.sql("SELECT e.*, c.subject, k.display_name FROM platform.chat_queue_entry e "
                            + "JOIN platform.chat_conversation c ON c.tenant_id = e.tenant_id "
                            + "AND c.id = e.conversation_id "
                            + "JOIN platform.chat_contact k ON k.tenant_id = c.tenant_id AND k.id = c.contact_id "
                            + "WHERE e.tenant_id = :tenant AND e.inbox_id = :inbox AND e.status = 'WAITING' "
                            + "ORDER BY e.queued_at, e.id LIMIT :limit")
                    .param("tenant", tenantId).param("inbox", inboxId).param("limit", limit)
                    .query((rs, i) -> new QueueEntry(rs.getObject("id", UUID.class),
                            rs.getObject("conversation_id", UUID.class), rs.getObject("inbox_id", UUID.class),
                            rs.getString("status"), instant(rs, "queued_at"), rs.getInt("attempt_count"),
                            rs.getString("subject"), rs.getString("display_name")))
                    .list();
        });
    }

    /** Accepting what you already accepted answers the same. */
    public Assignment accept(Jwt token, UUID tenantId, UUID workspaceId, UUID assignmentId) {
        return agentOf(token, tenantId, workspaceId, staff -> {
            var held = lockOwn(staff, assignmentId);
            if (held.active()) {
                return view(tenantId, assignmentId);
            }
            requireOffer(held);
            var entry = entry(tenantId, workspaceId, held.queueEntryId());
            store.lockAgent(tenantId, staff.userId());
            requirePresent(tenantId, entry.inboxId(), staff.userId());
            // Loses to the expiry, and to the clock: only an offer that still runs can be taken
            if (jdbc.sql("UPDATE platform.chat_assignment SET status = 'ACTIVE', accepted_at = clock_timestamp() "
                            + "WHERE tenant_id = :tenant AND id = :id AND status = 'OFFERED' "
                            + "AND offer_expires_at > clock_timestamp()")
                    .param("tenant", tenantId).param("id", assignmentId).update() == 0) {
                throw ChatError.OFFER_EXPIRED.refuse();
            }
            AssignmentStore.one(jdbc.sql("UPDATE platform.chat_agent SET "
                            + "reserved_count = greatest(reserved_count - 1, 0), active_count = active_count + 1, "
                            + "version = version + 1 WHERE tenant_id = :tenant AND user_id = :user")
                    .param("tenant", tenantId).param("user", staff.userId()).update());
            store.count("accepted");
            take(staff, held.queueEntryId(), "OFFERED", held.conversationId());
            return view(tenantId, assignmentId);
        });
    }

    public Assignment decline(Jwt token, UUID tenantId, UUID workspaceId, UUID assignmentId) {
        return agentOf(token, tenantId, workspaceId, staff -> {
            var held = lockOwn(staff, assignmentId);
            if ("DECLINED".equals(held.status())) {
                return view(tenantId, assignmentId);
            }
            requireOffer(held);
            if (!store.endOffer(tenantId, held, "DECLINED", "offer_expires_at > clock_timestamp()")) {
                throw ChatError.OFFER_EXPIRED.refuse();
            }
            outbox.ended(tenantId, held.conversationId(), "assignment.declined", held.queueEntryId(),
                    held.agentUserId(), held.id(), null);
            Assignment declined = view(tenantId, assignmentId);
            outbox.due(tenantId, "DISPATCH", "OUTBOX");
            return declined;
        });
    }

    /** Takes a waiting entry without an offer. Claiming what you hold already answers the same. */
    public Assignment claim(Jwt token, UUID tenantId, UUID workspaceId, UUID entryId) {
        return agentOf(token, tenantId, workspaceId, staff -> {
            Entry entry = entry(tenantId, workspaceId, entryId);
            String status = store.lockEntry(tenantId, entryId);
            store.lockConversation(tenantId, entry.conversationId());
            if (!"WAITING".equals(status)) {
                UUID own = jdbc.sql("SELECT id FROM platform.chat_assignment WHERE tenant_id = :tenant "
                                + "AND queue_entry_id = :entry AND agent_user_id = :user AND status = 'ACTIVE'")
                        .param("tenant", tenantId).param("entry", entryId).param("user", staff.userId())
                        .query(UUID.class).optional().orElseThrow(ChatError.QUEUE_ENTRY_NOT_WAITING::refuse);
                return view(tenantId, own);
            }
            String workforce = store.lockAgent(tenantId, staff.userId());
            if (!"AVAILABLE".equals(workforce)) {
                throw ChatError.AGENT_NOT_ELIGIBLE.refuse();
            }
            requirePresent(tenantId, entry.inboxId(), staff.userId());
            if (jdbc.sql("UPDATE platform.chat_agent SET active_count = active_count + 1, "
                            + "last_assigned_at = clock_timestamp(), version = version + 1 "
                            + "WHERE tenant_id = :tenant AND user_id = :user "
                            + "AND active_count + reserved_count < max_concurrent")
                    .param("tenant", tenantId).param("user", staff.userId()).update() == 0) {
                throw ChatError.CAPACITY_UNAVAILABLE.refuse();
            }
            UUID id = jdbc.sql("INSERT INTO platform.chat_assignment (tenant_id, workspace_id, conversation_id, "
                            + "queue_entry_id, agent_user_id, status, source, accepted_at) VALUES (:tenant, "
                            + ":workspace, :conversation, :entry, :user, 'ACTIVE', 'MANUAL_PICK', clock_timestamp()) "
                            + "RETURNING id")
                    .param("tenant", tenantId).param("workspace", workspaceId)
                    .param("conversation", entry.conversationId()).param("entry", entryId)
                    .param("user", staff.userId()).query(UUID.class).single();
            take(staff, entryId, "WAITING", entry.conversationId());
            return view(tenantId, id);
        });
    }

    // What accepting and claiming end with; the pending work goes last
    private void take(Staff staff, UUID entryId, String from, UUID conversationId) {
        store.consume(staff.tenantId(), entryId, from);
        store.handling(staff.tenantId(), conversationId, "HUMAN_ACTIVE");
        store.join(staff.tenantId(), staff.workspaceId(), conversationId, staff.userId());
        outbox.add(staff.tenantId(), conversationId, "assignment.accepted", entryId, null, null);
        // Accepting frees a pending offer: whoever waits may now be offered
        outbox.due(staff.tenantId(), "DISPATCH", "OUTBOX", "PRESENCE");
    }

    private <T> T agentOf(Jwt token, UUID tenantId, UUID workspaceId, java.util.function.Function<Staff, T> work) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_AGENT), work);
    }

    // Another agent's assignment does not exist. Entry, conversation, then the assignment
    private AssignmentStore.Held lockOwn(Staff staff, UUID assignmentId) {
        var ids = jdbc.sql("SELECT queue_entry_id, conversation_id FROM platform.chat_assignment "
                        + "WHERE tenant_id = :tenant AND workspace_id = :workspace AND id = :id "
                        + "AND agent_user_id = :user")
                .param("tenant", staff.tenantId()).param("workspace", staff.workspaceId()).param("id", assignmentId)
                .param("user", staff.userId())
                .query((rs, i) -> new UUID[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)})
                .optional().orElseThrow(ChatError.NOT_FOUND::refuse);
        store.lockEntry(staff.tenantId(), ids[0]);
        store.lockConversation(staff.tenantId(), ids[1]);
        return store.lockAssignment(staff.tenantId(), assignmentId);
    }

    private static void requireOffer(AssignmentStore.Held held) {
        if ("EXPIRED".equals(held.status())) {
            throw ChatError.OFFER_EXPIRED.refuse();
        }
        if (!held.offered()) {
            throw ChatError.ASSIGNMENT_STATE_CONFLICT.refuse();
        }
    }

    private void requirePresent(UUID tenantId, UUID inboxId, UUID userId) {
        if (!store.connected(tenantId, userId) || !store.inInbox(tenantId, inboxId, userId)) {
            throw ChatError.AGENT_NOT_ELIGIBLE.refuse();
        }
    }

    private void requireEnrolled(UUID tenantId, UUID userId) {
        jdbc.sql("SELECT user_id FROM platform.chat_agent WHERE tenant_id = :tenant AND user_id = :user")
                .param("tenant", tenantId).param("user", userId).query(UUID.class).optional()
                .orElseThrow(ChatError.NOT_FOUND::refuse);
    }

    private Entry entry(UUID tenantId, UUID workspaceId, UUID entryId) {
        return jdbc.sql("SELECT inbox_id, conversation_id FROM platform.chat_queue_entry WHERE tenant_id = :tenant "
                        + "AND workspace_id = :workspace AND id = :id")
                .param("tenant", tenantId).param("workspace", workspaceId).param("id", entryId)
                .query((rs, i) -> new Entry(rs.getObject("inbox_id", UUID.class),
                        rs.getObject("conversation_id", UUID.class)))
                .optional().orElseThrow(ChatError.NOT_FOUND::refuse);
    }

    private Assignment view(UUID tenantId, UUID assignmentId) {
        return jdbc.sql(SELECT + "AND a.id = :id").param("tenant", tenantId).param("id", assignmentId)
                .query((rs, i) -> assignment(rs)).single();
    }

    private static Assignment assignment(ResultSet rs) throws SQLException {
        return new Assignment(rs.getObject("id", UUID.class), rs.getObject("workspace_id", UUID.class),
                rs.getObject("inbox_id", UUID.class), rs.getObject("conversation_id", UUID.class),
                rs.getObject("queue_entry_id", UUID.class), rs.getObject("agent_user_id", UUID.class),
                rs.getString("status"), rs.getString("source"), instant(rs, "offered_at"),
                instant(rs, "offer_expires_at"), instant(rs, "accepted_at"), instant(rs, "released_at"),
                rs.getString("subject"), rs.getString("display_name"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
