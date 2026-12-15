package com.brewflock.platformservice.chat.internal.assignment;

import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.events.Outbox;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Offers waiting conversations to agents, oldest first. Every instance runs it: row locks keep them apart. */
@Component
public class Dispatcher {

    private static final int MAX_PER_TENANT = 20;

    private enum Offer { MADE, NOTHING_WAITING, NO_AGENT }

    // One statement and SKIP LOCKED, so dispatchers never wait for, or deadlock on, each other's agents. The
    // last decliner goes last
    private static final String PICK = """
            SELECT a.user_id FROM platform.chat_agent a
            JOIN platform.chat_agent_inbox i ON i.tenant_id = a.tenant_id AND i.user_id = a.user_id
                AND i.inbox_id = :inbox AND i.enabled
            WHERE a.tenant_id = :tenant AND a.workforce_status = 'AVAILABLE' AND a.user_id NOT IN (:excluded)
                AND a.active_count + a.reserved_count < a.max_concurrent AND a.reserved_count < a.max_pending_offers
                AND EXISTS (SELECT 1 FROM platform.chat_agent_session s WHERE s.tenant_id = a.tenant_id
                    AND s.user_id = a.user_id AND s.status = 'CONNECTED' AND s.lease_expires_at > clock_timestamp())
            ORDER BY coalesce(a.user_id = CAST(:declined AS uuid), false),
                (a.active_count + a.reserved_count)::numeric / NULLIF(a.max_concurrent, 0),
                a.last_assigned_at NULLS FIRST, a.user_id
            LIMIT 1 FOR NO KEY UPDATE OF a SKIP LOCKED
            """;

    private record Entry(UUID id, UUID conversationId, UUID lastDeclined) {
    }

    private final ChatScope scope;
    private final AssignmentStore store;
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final Duration offerTtl;

    Dispatcher(ChatScope scope, AssignmentStore store, Outbox outbox, JdbcClient jdbc,
               @Value("${app.chat.offer-ttl:30s}") Duration offerTtl) {
        this.scope = scope;
        this.store = store;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.offerTtl = offerTtl;
    }

    public void tick() {
        outbox.forDueTenants("DISPATCH", this::dispatch);
    }

    private void dispatch(UUID tenantId) {
        List<UUID> inboxes = scope.tenant(tenantId, () -> !scope.chatAvailable(tenantId) ? null
                : jdbc.sql("SELECT DISTINCT inbox_id FROM platform.chat_queue_entry WHERE tenant_id = :tenant "
                        + "AND status = 'WAITING' AND next_attempt_at <= now()")
                .param("tenant", tenantId).query(UUID.class).list());
        int offers = 0;
        // Null: the tenant is suspended or has no chat, so nothing can be taken
        boolean blocked = inboxes == null;
        for (UUID inboxId : blocked ? List.<UUID>of() : inboxes) {
            Offer offer = Offer.MADE;
            while (offers < MAX_PER_TENANT && offer == Offer.MADE) {
                offer = scope.tenant(tenantId, () -> offerNext(tenantId, inboxId));
                offers += offer == Offer.MADE ? 1 : 0;
            }
            blocked |= offer == Offer.NO_AGENT;
        }
        // Work nobody can take is not due again at once, or every tick would try it. A producer's note and an
        // agent's heartbeat still bring it forward
        String next = blocked && offers == 0
                ? "SELECT greatest(min(next_attempt_at), clock_timestamp() + interval '2 seconds') "
                + "FROM platform.chat_queue_entry WHERE tenant_id = :tenant AND status = 'WAITING' HAVING count(*) > 0"
                : "SELECT min(next_attempt_at) FROM platform.chat_queue_entry "
                + "WHERE tenant_id = :tenant AND status = 'WAITING'";
        scope.tenant(tenantId, () -> {
            outbox.rearm(tenantId, "DISPATCH", next);
            return null;
        });
    }

    /** One offer for the inbox's oldest due entry that no one else is working on. */
    private Offer offerNext(UUID tenantId, UUID inboxId) {
        Entry entry = jdbc.sql("SELECT id, conversation_id, last_declined_user_id FROM platform.chat_queue_entry "
                        + "WHERE tenant_id = :tenant AND inbox_id = :inbox AND status = 'WAITING' "
                        + "AND next_attempt_at <= now() ORDER BY queued_at, id LIMIT 1 FOR NO KEY UPDATE SKIP LOCKED")
                .param("tenant", tenantId).param("inbox", inboxId)
                .query((rs, i) -> new Entry(rs.getObject("id", UUID.class),
                        rs.getObject("conversation_id", UUID.class),
                        rs.getObject("last_declined_user_id", UUID.class)))
                .optional().orElse(null);
        if (entry == null) {
            return Offer.NOTHING_WAITING;
        }
        var conversation = store.lockConversation(tenantId, entry.conversationId());
        UUID agent = pick(tenantId, conversation.workspaceId(), inboxId, entry.lastDeclined());
        if (agent == null) {
            return Offer.NO_AGENT;
        }
        // The condition again: whatever picked the agent, a slot is only taken while there is one
        AssignmentStore.one(jdbc.sql("UPDATE platform.chat_agent SET reserved_count = reserved_count + 1, "
                        + "last_assigned_at = clock_timestamp(), version = version + 1 WHERE tenant_id = :tenant "
                        + "AND user_id = :user AND active_count + reserved_count < max_concurrent "
                        + "AND reserved_count < max_pending_offers")
                .param("tenant", tenantId).param("user", agent).update());
        jdbc.sql("INSERT INTO platform.chat_assignment (tenant_id, workspace_id, conversation_id, queue_entry_id, "
                        + "agent_user_id, status, source, offered_at, offer_expires_at) "
                        + "VALUES (:tenant, :workspace, :conversation, :entry, :agent, 'OFFERED', 'AUTO', "
                        + "clock_timestamp(), clock_timestamp() + make_interval(secs => :ttl))")
                .param("tenant", tenantId).param("workspace", conversation.workspaceId())
                .param("conversation", entry.conversationId()).param("entry", entry.id()).param("agent", agent)
                .param("ttl", offerTtl.toMillis() / 1000.0).update();
        AssignmentStore.one(jdbc.sql("UPDATE platform.chat_queue_entry SET status = 'OFFERED', "
                        + "attempt_count = attempt_count + 1, version = version + 1 "
                        + "WHERE tenant_id = :tenant AND id = :id AND status = 'WAITING'")
                .param("tenant", tenantId).param("id", entry.id()).update());
        store.handling(tenantId, entry.conversationId(), "OFFERED");
        outbox.add(tenantId, entry.conversationId(), "assignment.offered", entry.id(), null, null);
        store.count("offered");
        outbox.due(tenantId, "OFFER_EXPIRY", "OUTBOX", "PRESENCE");
        return Offer.MADE;
    }

    private UUID pick(UUID tenantId, UUID workspaceId, UUID inboxId, UUID lastDeclined) {
        // Never empty, as SQL needs; no user has the nil id
        var excluded = new ArrayList<>(List.of(new UUID(0, 0)));
        while (true) {
            UUID agent = jdbc.sql(PICK).param("tenant", tenantId).param("inbox", inboxId)
                    .param("excluded", excluded).param("declined", lastDeclined)
                    .query(UUID.class).optional().orElse(null);
            if (agent == null || scope.handles(tenantId, agent, workspaceId)) {
                return agent;
            }
            excluded.add(agent);
        }
    }
}
