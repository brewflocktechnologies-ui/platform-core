package com.brewflock.platformservice.chat.internal.assignment;

import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.events.Outbox;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Takes back offers that were not answered in time. */
@Component
public class OfferExpiry {

    private record Offer(UUID queueEntryId, UUID conversationId) {
    }

    private final ChatScope scope;
    private final AssignmentStore store;
    private final Outbox outbox;
    private final JdbcClient jdbc;

    OfferExpiry(ChatScope scope, AssignmentStore store, Outbox outbox, JdbcClient jdbc) {
        this.scope = scope;
        this.store = store;
        this.outbox = outbox;
        this.jdbc = jdbc;
    }

    public void tick() {
        outbox.forDueTenants("OFFER_EXPIRY", this::expire);
    }

    private void expire(UUID tenantId) {
        var expired = scope.tenant(tenantId, () -> jdbc.sql("SELECT id FROM platform.chat_assignment "
                        + "WHERE tenant_id = :tenant AND status = 'OFFERED' AND offer_expires_at <= clock_timestamp()")
                .param("tenant", tenantId).query(UUID.class).list());
        for (UUID assignmentId : expired) {
            scope.tenant(tenantId, () -> {
                expire(tenantId, assignmentId);
                return null;
            });
        }
        scope.tenant(tenantId, () -> {
            outbox.rearm(tenantId, "OFFER_EXPIRY", "SELECT min(offer_expires_at) FROM platform.chat_assignment "
                    + "WHERE tenant_id = :tenant AND status = 'OFFERED'");
            return null;
        });
    }

    // Does nothing if the offer was answered or ended meanwhile
    private void expire(UUID tenantId, UUID assignmentId) {
        Offer offer = jdbc.sql("SELECT queue_entry_id, conversation_id FROM platform.chat_assignment "
                        + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenantId).param("id", assignmentId)
                .query((rs, i) -> new Offer(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).single();
        store.lockEntry(tenantId, offer.queueEntryId());
        store.lockConversation(tenantId, offer.conversationId());
        var held = store.lockAssignment(tenantId, assignmentId);
        if (store.endOffer(tenantId, held, "EXPIRED", "offer_expires_at <= clock_timestamp()")) {
            store.awayIfOffersGoUnanswered(tenantId, held.agentUserId());
            outbox.ended(tenantId, held.conversationId(), "assignment.expired", held.queueEntryId(),
                    held.agentUserId(), held.id(), null);
            outbox.due(tenantId, "DISPATCH", "OUTBOX");
        }
    }
}
