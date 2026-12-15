package com.brewflock.platformservice.chat.internal.conversation;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.Caller;
import com.brewflock.platformservice.chat.internal.realtime.Centrifugo;
import com.brewflock.platformservice.chat.internal.realtime.Centrifugo.Publication;
import com.brewflock.platformservice.chat.internal.realtime.RealtimeRouting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * "Is typing": told to the other side straight through Centrifugo. Nothing is stored and no event is written,
 * and nothing is kept here, so any instance does the same. Best effort: what cannot be delivered is dropped.
 * The channel is found inside the tenant transaction, the call to Centrifugo is made after it.
 */
@Service
public class Typing {

    private static final Logger LOG = LoggerFactory.getLogger(Typing.class);

    private final ChatScope scope;
    private final ConversationService conversations;
    private final Centrifugo centrifugo;

    Typing(ChatScope scope, ConversationService conversations, Centrifugo centrifugo) {
        this.scope = scope;
        this.conversations = conversations;
        this.centrifugo = centrifugo;
    }

    public void fromCustomer(String session, String origin, UUID conversationId, boolean typing) {
        // Customers may only be in their own conversations: require() does not show others
        Optional<String> channel = scope.customer(session, origin, visitor -> {
            var conversation = conversations.require(Caller.of(visitor), conversationId);
            if (!"OPEN".equals(conversation.lifecycle()) || conversation.assignedAgentUserId() == null) {
                return Optional.empty();
            }
            return Optional.of(RealtimeRouting.agentChannel(visitor.tenantId(), conversation.assignedAgentUserId()));
        });
        channel.ifPresent(to -> publish(to, conversationId, typing));
    }

    public void fromAgent(Jwt token, UUID tenantId, UUID workspaceId, UUID conversationId, boolean typing) {
        Optional<String> channel = scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_AGENT), staff -> {
            var conversation = conversations.require(Caller.of(staff), conversationId);
            if (!"OPEN".equals(conversation.lifecycle())) {
                return Optional.empty();
            }
            if (!staff.userId().equals(conversation.assignedAgentUserId())) {
                throw ChatError.NOT_ASSIGNED.refuse();
            }
            return Optional.of(RealtimeRouting.contactChannel(tenantId, conversation.customer().contactId()));
        });
        channel.ifPresent(to -> publish(to, conversationId, typing));
    }

    private void publish(String channel, UUID conversationId, boolean typing) {
        if (!centrifugo.configured()) {
            return;
        }
        var eventId = UUID.randomUUID().toString();
        var data = new LinkedHashMap<String, Object>();
        data.put("eventId", eventId);
        data.put("type", "typing");
        data.put("conversationId", conversationId.toString());
        data.put("typing", typing);
        try {
            centrifugo.publish(eventId, List.of(new Publication(channel, data)));
        } catch (RuntimeException e) {
            LOG.warn("A typing signal was not delivered: {}", e.getClass().getSimpleName());
        }
    }
}
