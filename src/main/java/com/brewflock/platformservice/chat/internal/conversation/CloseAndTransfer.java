package com.brewflock.platformservice.chat.internal.conversation;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.ChatScope.Staff;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentStore;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentStore.Current;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentStore.Held;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.Caller;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.Conversation;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.StaffConversation;
import com.brewflock.platformservice.chat.internal.events.Outbox;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.UUID;

/** Ends what is going on with a conversation: closes it, or sends it to another inbox. */
@Service
public class CloseAndTransfer {

    private static final Set<String> STAFF = Set.of(Permissions.CHAT_AGENT, Permissions.CHAT_SUPERVISE);

    private final ChatScope scope;
    private final ConversationService conversations;
    private final AssignmentStore store;
    private final Outbox outbox;
    private final JdbcClient jdbc;

    CloseAndTransfer(ChatScope scope, ConversationService conversations, AssignmentStore store, Outbox outbox,
                     JdbcClient jdbc) {
        this.scope = scope;
        this.conversations = conversations;
        this.store = store;
        this.outbox = outbox;
        this.jdbc = jdbc;
    }

    /** Closing a closed conversation changes nothing. */
    public Conversation closeAsCustomer(String session, String origin, UUID conversationId) {
        return scope.customer(session, origin, visitor -> {
            Caller caller = Caller.of(visitor);
            conversations.require(caller, conversationId);
            Current current = store.lockCurrent(visitor.tenantId(), conversationId);
            if (current.conversation().open()) {
                close(visitor.tenantId(), conversationId, current, "CUSTOMER_CLOSED");
            }
            return conversations.require(caller, conversationId).forCustomer();
        });
    }

    /** The assigned agent or a supervisor. Repeating it, also after having had it, changes nothing. */
    public StaffConversation closeAsStaff(Jwt token, UUID tenantId, UUID workspaceId, UUID conversationId) {
        return scope.staff(token, tenantId, workspaceId, STAFF, staff -> {
            Caller caller = Caller.of(staff);
            conversations.require(caller, conversationId);
            Current current = store.lockCurrent(tenantId, conversationId);
            boolean own = holds(staff, current);
            boolean open = current.conversation().open();
            if (!own && !staff.may(Permissions.CHAT_SUPERVISE) && (open || !hadIt(staff, conversationId))) {
                throw ChatError.NOT_ASSIGNED.refuse();
            }
            if (open) {
                close(tenantId, conversationId, current, own ? "AGENT_CLOSED" : "SUPERVISOR_CLOSED");
            }
            return conversations.require(caller, conversationId);
        });
    }

    /** Releases whoever has it and queues it again in another inbox of the workspace. */
    public StaffConversation transfer(Jwt token, UUID tenantId, UUID workspaceId, UUID conversationId,
                                      UUID toInboxId) {
        return scope.staff(token, tenantId, workspaceId, STAFF, staff -> {
            Caller caller = Caller.of(staff);
            conversations.require(caller, conversationId);
            Current current = store.lockCurrent(tenantId, conversationId);
            if (!staff.may(Permissions.CHAT_SUPERVISE) && !holds(staff, current)) {
                throw ChatError.NOT_ASSIGNED.refuse();
            }
            if (!current.conversation().open()) {
                throw ChatError.CONVERSATION_CLOSED.refuse();
            }
            UUID from = current.conversation().inboxId();
            jdbc.sql("SELECT id FROM platform.chat_inbox WHERE tenant_id = :tenant AND workspace_id = :workspace "
                            + "AND id = :id AND id <> :from AND status = 'ACTIVE'")
                    .param("tenant", tenantId).param("workspace", workspaceId).param("id", toInboxId)
                    .param("from", from).query(UUID.class).optional()
                    .orElseThrow(ChatError.INBOX_NOT_AVAILABLE::refuse);

            Held held = current.held();
            if (held != null) {
                store.release(tenantId, held, "RELEASED");
            }
            if (current.entryId() != null) {
                store.cancel(tenantId, current.entryId());
            }
            AssignmentStore.Conversation conversation = current.conversation();
            jdbc.sql("UPDATE platform.chat_conversation SET inbox_id = :inbox, handling_state = 'QUEUED', "
                            + "version = version + 1 WHERE tenant_id = :tenant AND id = :id")
                    .param("inbox", toInboxId).param("tenant", tenantId).param("id", conversationId).update();
            UUID entry = store.enqueue(tenantId, conversation.workspaceId(), toInboxId, conversationId);
            UUID agent = held == null ? null : held.agentUserId();
            UUID assignment = held == null ? null : held.id();
            if (held != null) {
                outbox.ended(tenantId, conversationId, "assignment.released", held.queueEntryId(), agent,
                        assignment, null);
            }
            outbox.ended(tenantId, conversationId, "conversation.transferred", entry, agent, assignment, from);
            outbox.add(tenantId, conversationId, "queue.entry.created", entry, null, null);
            StaffConversation transferred = conversations.require(caller, conversationId);
            outbox.due(tenantId, "DISPATCH", "OUTBOX");
            return transferred;
        });
    }

    // Locks held: from lockCurrent. The offer or assignment is released once, a current queue entry cancelled
    private void close(UUID tenantId, UUID conversationId, Current current, String reason) {
        Held held = current.held();
        if (held != null) {
            store.release(tenantId, held, "RELEASED");
        }
        if (current.entryId() != null) {
            store.cancel(tenantId, current.entryId());
        }
        jdbc.sql("UPDATE platform.chat_conversation SET lifecycle = 'CLOSED', handling_state = 'UNASSIGNED', "
                        + "closed_at = clock_timestamp(), close_reason = :reason, version = version + 1 "
                        + "WHERE tenant_id = :tenant AND id = :id AND lifecycle = 'OPEN'")
                .param("reason", reason).param("tenant", tenantId).param("id", conversationId).update();
        if (held == null) {
            outbox.add(tenantId, conversationId, "conversation.closed", current.entryId(), null, null);
        } else {
            outbox.ended(tenantId, conversationId, "assignment.released", held.queueEntryId(), held.agentUserId(),
                    held.id(), null);
            outbox.ended(tenantId, conversationId, "conversation.closed", held.queueEntryId(), held.agentUserId(),
                    held.id(), null);
        }
        // A slot that just came free is there for whoever waits
        if (held == null) {
            outbox.due(tenantId, "OUTBOX");
        } else {
            outbox.due(tenantId, "DISPATCH", "OUTBOX");
        }
    }

    private static boolean holds(Staff staff, Current current) {
        return current.held() != null && current.held().active()
                && current.held().agentUserId().equals(staff.userId());
    }

    private boolean hadIt(Staff staff, UUID conversationId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM platform.chat_participant WHERE tenant_id = :tenant "
                        + "AND conversation_id = :conversation AND user_id = :user)")
                .param("tenant", staff.tenantId()).param("conversation", conversationId)
                .param("user", staff.userId()).query(Boolean.class).single();
    }
}
