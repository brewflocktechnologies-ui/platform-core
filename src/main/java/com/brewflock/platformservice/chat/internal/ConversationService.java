package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AgentAssignmentService;
import com.brewflock.platformservice.allocation.AllocationException;
import com.brewflock.platformservice.allocation.ConversationAssignedEvent;
import com.brewflock.platformservice.allocation.ConversationUnassignedEvent;
import com.brewflock.platformservice.allocation.ResourceNotFoundException;
import com.brewflock.platformservice.tenant.TenantSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Conversations and messages. Each public method is one transaction that changes the state and writes
 * its event to the outbox. Lock order everywhere: conversation, then queue entry, then agent.
 */
@Service
class ConversationService {
    private static final Duration VISITOR_SESSION = Duration.ofHours(24);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CONVERSATION_NOT_FOUND = "Conversation not found";

    private final ChatStore store;
    private final ChatEvents events;
    private final TenantSession tenantSession;
    private final AgentAssignmentService assignments;

    ConversationService(ChatStore store, ChatEvents events, TenantSession tenantSession,
                        AgentAssignmentService assignments) {
        this.store = store;
        this.events = events;
        this.tenantSession = tenantSession;
        this.assignments = assignments;
    }

    record Started(UUID conversationId, String visitorToken, VisitorMessage message) {}

    /** What a visitor may know about their conversation: nothing about agents or internal notes. */
    record VisitorConversation(UUID id, String status, String assignmentStatus, Instant createdAt) {
        static VisitorConversation of(ChatStore.Conversation c) {
            return new VisitorConversation(c.id(), c.status(), c.assignmentStatus(), c.createdAt());
        }
    }

    record VisitorMessage(UUID id, long sequenceNo, UUID clientMessageId, String senderType, String visibility,
                          String content, Instant createdAt) {
        static VisitorMessage of(ChatStore.Message m) {
            return new VisitorMessage(m.id(), m.sequenceNo(), m.clientMessageId(), m.senderType(), m.visibility(),
                    m.content(), m.createdAt());
        }
    }

    // ---- visitor ----

    @Transactional
    public Started start(UUID tenant, UUID inboxId, String displayName, String content, UUID clientMessageId) {
        tenantSession.apply(tenant);
        ChatStore.Inbox inbox = store.findInbox(tenant, inboxId)
                .orElseThrow(() -> new ResourceNotFoundException("Inbox not found"));
        // Without a queue nobody would ever see the conversation
        UUID queue = store.findQueue(tenant, inboxId)
                .orElseThrow(() -> new AllocationException("Inbox is not accepting conversations"));

        UUID contact = store.insertContact(tenant, displayName);
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        store.insertVisitorSession(tenant, contact, inbox.channelId(), hash(token), Instant.now().plus(VISITOR_SESSION));

        UUID conversationId = store.insertConversation(tenant, inbox, inboxId, contact);
        store.enqueue(tenant, queue, conversationId);
        events.conversationChanged(tenant, conversationId, "created", null);

        ChatStore.Conversation conversation = store.findConversation(tenant, conversationId).orElseThrow();
        ChatStore.Message message = store.insertMessage(tenant, conversation, clientMessageId, "CUSTOMER",
                contact, "PUBLIC", content);
        events.messageCreated(tenant, conversation, message);
        return new Started(conversationId, token, VisitorMessage.of(message));
    }

    @Transactional(readOnly = true)
    public VisitorConversation visitorConversation(UUID tenant, String token, UUID conversationId) {
        tenantSession.apply(tenant);
        return VisitorConversation.of(owned(tenant, token, store.findConversation(tenant, conversationId)));
    }

    @Transactional(readOnly = true)
    public List<VisitorMessage> visitorHistory(UUID tenant, String token, UUID conversationId, long after, int limit) {
        tenantSession.apply(tenant);
        owned(tenant, token, store.findConversation(tenant, conversationId));
        return store.findMessages(tenant, conversationId, after, limit, true).stream().map(VisitorMessage::of).toList();
    }

    @Transactional
    public VisitorMessage visitorSend(UUID tenant, String token, UUID conversationId, String content,
                                         UUID clientMessageId) {
        tenantSession.apply(tenant);
        owned(tenant, token, store.findConversation(tenant, conversationId));
        ChatStore.Conversation conversation = store.lockConversation(tenant, conversationId).orElseThrow();
        return VisitorMessage.of(
                append(tenant, conversation, clientMessageId, "CUSTOMER", conversation.contactId(), "PUBLIC", content));
    }

    // ---- agent ----

    @Transactional(readOnly = true)
    public ChatStore.Agent agent(UUID tenant, UUID agentId) {
        tenantSession.apply(tenant);
        return requireAgent(tenant, agentId);
    }

    @Transactional(readOnly = true)
    public List<ChatStore.Conversation> queue(UUID tenant, UUID agentId, int limit) {
        tenantSession.apply(tenant);
        requireAgent(tenant, agentId);
        return store.findWaitingFor(tenant, agentId, limit);
    }

    @Transactional(readOnly = true)
    public List<ChatStore.Conversation> assigned(UUID tenant, UUID agentId, int limit) {
        tenantSession.apply(tenant);
        requireAgent(tenant, agentId);
        return store.findAssignedTo(tenant, agentId, limit);
    }

    @Transactional(readOnly = true)
    public List<ChatStore.Message> agentHistory(UUID tenant, UUID agentId, UUID conversationId, long after, int limit) {
        tenantSession.apply(tenant);
        ChatStore.Conversation conversation = store.findConversation(tenant, conversationId)
                .orElseThrow(() -> new ResourceNotFoundException(CONVERSATION_NOT_FOUND));
        if (!store.isInboxMember(tenant, conversation.inboxId(), agentId)) {
            throw new ChatForbiddenException("Agent is not a member of the conversation's inbox");
        }
        return store.findMessages(tenant, conversationId, after, limit, false);
    }

    @Transactional
    public ChatStore.Message agentSend(UUID tenant, UUID agentId, UUID conversationId, String content,
                                       UUID clientMessageId, String visibility) {
        tenantSession.apply(tenant);
        ChatStore.Conversation conversation = assignedTo(tenant, agentId, conversationId);
        return append(tenant, conversation, clientMessageId, "AGENT", agentId, visibility, content);
    }

    /** Ends the conversation and frees the agent's capacity through allocation, which keeps the history. */
    @Transactional
    public void resolve(UUID tenant, UUID agentId, UUID conversationId) {
        tenantSession.apply(tenant);
        assignedTo(tenant, agentId, conversationId);
        store.markResolved(tenant, conversationId);
        assignments.unassignConversation(tenant, conversationId, "RESOLVED");
        events.conversationChanged(tenant, conversationId, "resolved", agentId);
    }

    // ---- allocation events: written in the same transaction as the assignment ----

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void onAssigned(ConversationAssignedEvent event) {
        store.closeQueueEntry(event.tenantId(), event.conversationId(), "ASSIGNED");
        events.conversationChanged(event.tenantId(), event.conversationId(), "assigned", event.agentId());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void onUnassigned(ConversationUnassignedEvent event) {
        store.findConversation(event.tenantId(), event.conversationId())
                .filter(ConversationService::isOpen)
                .ifPresent(c -> store.findQueue(event.tenantId(), c.inboxId())
                        .ifPresent(queue -> {
                            store.enqueue(event.tenantId(), queue, c.id());
                            assignments.markQueued(event.tenantId(), c.id());
                        }));
        events.conversationChanged(event.tenantId(), event.conversationId(), "unassigned", event.agentId());
    }

    // ---- shared ----

    private ChatStore.Message append(UUID tenant, ChatStore.Conversation conversation, UUID clientMessageId,
                                     String senderType, UUID senderId, String visibility, String content) {
        // Under the conversation lock, so a retry cannot race its original
        Optional<ChatStore.Message> existing = store.findByClientId(tenant, conversation.id(), clientMessageId);
        if (existing.isPresent()) {
            ChatStore.Message message = existing.get();
            if (!message.senderType().equals(senderType) || !senderId.equals(message.senderId())) {
                throw new AllocationException("clientMessageId is already used in this conversation");
            }
            return message;
        }
        if (!isOpen(conversation)) {
            throw new AllocationException("Conversation is " + conversation.status().toLowerCase(Locale.ROOT));
        }
        ChatStore.Message message = store.insertMessage(tenant, conversation, clientMessageId, senderType,
                senderId, visibility, content);
        events.messageCreated(tenant, conversation, message);
        return message;
    }

    private static boolean isOpen(ChatStore.Conversation conversation) {
        return "OPEN".equals(conversation.status()) || "PENDING".equals(conversation.status());
    }

    /** The visitor may only touch conversations of the contact their token belongs to. */
    private ChatStore.Conversation owned(UUID tenant, String token, Optional<ChatStore.Conversation> conversation) {
        UUID contact = store.findVisitorContact(tenant, hash(token))
                .orElseThrow(() -> new ChatForbiddenException("Invalid or expired visitor token"));
        // Same answer for "missing" and "someone else's", so ids cannot be probed
        return conversation.filter(c -> c.contactId().equals(contact))
                .orElseThrow(() -> new ResourceNotFoundException(CONVERSATION_NOT_FOUND));
    }

    private ChatStore.Conversation assignedTo(UUID tenant, UUID agentId, UUID conversationId) {
        ChatStore.Conversation conversation = store.lockConversation(tenant, conversationId)
                .orElseThrow(() -> new ResourceNotFoundException(CONVERSATION_NOT_FOUND));
        if (!agentId.equals(conversation.assignedAgentId())) {
            throw new ChatForbiddenException("Conversation is not assigned to this agent");
        }
        return conversation;
    }

    private ChatStore.Agent requireAgent(UUID tenant, UUID agentId) {
        return store.findAgent(tenant, agentId)
                .orElseThrow(() -> new ResourceNotFoundException("Agent not found"));
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
