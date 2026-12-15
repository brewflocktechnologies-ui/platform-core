package com.brewflock.platformservice.chat.internal.assignment;

import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.events.Outbox;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Marks sessions whose lease ran out, takes work back from those who may no longer handle it (membership
 * revoked, workspace closed, tenant suspended) and reports counters that disagree with the assignments. Someone
 * who is merely gone keeps what they accepted: a supervisor moves it.
 */
@Component
public class PresenceSweeper {

    private static final Logger LOG = LoggerFactory.getLogger(PresenceSweeper.class);

    // One statement, so counters and assignments are compared as of one moment
    private static final String MISMATCHES = """
            SELECT g.user_id FROM platform.chat_agent g
            LEFT JOIN (SELECT agent_user_id, count(*) FILTER (WHERE status = 'ACTIVE') active,
                           count(*) FILTER (WHERE status = 'OFFERED') reserved
                       FROM platform.chat_assignment
                       WHERE tenant_id = :tenant AND status IN ('OFFERED', 'ACTIVE')
                       GROUP BY agent_user_id) a ON a.agent_user_id = g.user_id
            WHERE g.tenant_id = :tenant AND (g.active_count <> coalesce(a.active, 0)
                OR g.reserved_count <> coalesce(a.reserved, 0))
            """;

    private record Work(UUID assignmentId, UUID conversationId, UUID workspaceId, UUID inboxId, UUID agentUserId,
                        boolean offered) {
    }

    private final ChatScope scope;
    private final AssignmentStore store;
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final Counter mismatches;

    PresenceSweeper(ChatScope scope, AssignmentStore store, Outbox outbox, JdbcClient jdbc, MeterRegistry meters) {
        this.scope = scope;
        this.store = store;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.mismatches = meters.counter("chat.reconcile.mismatch");
    }

    public void tick() {
        outbox.forDueTenants("PRESENCE", this::sweep);
    }

    private void sweep(UUID tenantId) {
        List<Work> work = scope.tenant(tenantId, () -> {
            jdbc.sql("UPDATE platform.chat_agent_session SET status = 'STALE' WHERE tenant_id = :tenant "
                            + "AND status = 'CONNECTED' AND lease_expires_at <= clock_timestamp()")
                    .param("tenant", tenantId).update();
            return jdbc.sql("SELECT a.id, a.conversation_id, a.workspace_id, c.inbox_id, a.agent_user_id, "
                            + "a.status = 'OFFERED' offered FROM platform.chat_assignment a "
                            + "JOIN platform.chat_conversation c ON c.tenant_id = a.tenant_id "
                            + "AND c.id = a.conversation_id "
                            + "WHERE a.tenant_id = :tenant AND a.status IN ('OFFERED', 'ACTIVE')")
                    .param("tenant", tenantId)
                    .query((rs, i) -> new Work(rs.getObject("id", UUID.class),
                            rs.getObject("conversation_id", UUID.class), rs.getObject("workspace_id", UUID.class),
                            rs.getObject("inbox_id", UUID.class), rs.getObject("agent_user_id", UUID.class),
                            rs.getBoolean("offered")))
                    .list();
        });
        for (Work item : work) {
            scope.tenant(tenantId, () -> {
                if (!allowed(tenantId, item)) {
                    revoke(tenantId, item);
                }
                return null;
            });
        }
        scope.tenant(tenantId, () -> {
            jdbc.sql(MISMATCHES).param("tenant", tenantId).query(UUID.class).list().forEach(userId -> {
                LOG.error("Chat counters of agent {} disagree with their assignments", userId);
                mismatches.increment();
            });
            outbox.rearm(tenantId, "PRESENCE", "SELECT CASE WHEN "
                    + "EXISTS (SELECT 1 FROM platform.chat_agent_session WHERE tenant_id = :tenant "
                    + "AND status = 'CONNECTED') OR EXISTS (SELECT 1 FROM platform.chat_assignment "
                    + "WHERE tenant_id = :tenant AND status IN ('OFFERED', 'ACTIVE')) "
                    + "THEN clock_timestamp() + interval '15 seconds' END");
            return null;
        });
    }

    // An offer also needs the inbox: taken out of it, the agent could not accept anyway
    private boolean allowed(UUID tenantId, Work item) {
        return scope.handles(tenantId, item.agentUserId(), item.workspaceId())
                && (!item.offered() || store.inInbox(tenantId, item.inboxId(), item.agentUserId()));
    }

    private void revoke(UUID tenantId, Work item) {
        var current = store.lockCurrent(tenantId, item.conversationId());
        var held = current.held();
        if (held == null || !held.id().equals(item.assignmentId()) || allowed(tenantId, item)) {
            return;
        }
        if (held.offered()) {
            store.endOffer(tenantId, held, "REVOKED", "true");
            outbox.ended(tenantId, held.conversationId(), "assignment.revoked", held.queueEntryId(),
                    held.agentUserId(), held.id(), null);
        } else {
            store.release(tenantId, held, "REVOKED");
            store.count("REVOKED");
            store.handling(tenantId, held.conversationId(), "QUEUED");
            UUID entry = store.enqueue(tenantId, current.conversation().workspaceId(),
                    current.conversation().inboxId(), held.conversationId());
            outbox.ended(tenantId, held.conversationId(), "assignment.revoked", held.queueEntryId(),
                    held.agentUserId(), held.id(), null);
            outbox.add(tenantId, held.conversationId(), "queue.entry.created", entry, null, null);
        }
        outbox.due(tenantId, "DISPATCH", "OUTBOX");
    }
}
