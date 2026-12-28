package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.contracts.chat.v1.AgentStatus;
import com.brewflock.contracts.chat.v1.AssignmentSource;
import com.brewflock.contracts.chat.v1.AssignmentStatus;
import com.brewflock.contracts.chat.v1.ConversationLifecycle;
import com.brewflock.contracts.chat.v1.HandlingState;
import com.brewflock.contracts.chat.v1.InboxStatus;
import com.brewflock.contracts.chat.v1.QueueEntryStatus;
import com.brewflock.contracts.chat.v1.SenderType;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentService;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService;
import com.brewflock.platformservice.chat.internal.conversation.MessageService;
import com.brewflock.platformservice.chat.internal.setup.SetupService;
import com.brewflock.platformservice.chat.internal.workforce.AgentService;
import com.brewflock.platformservice.grpc.GrpcRequests;
import com.google.protobuf.ProtocolMessageEnum;
import io.grpc.Status;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

/** What the chat adapters put on the wire, and the bounds of the controllers' query parameters. */
final class ChatProto {

    record Limit(@Min(1) @Max(100) int limit) {
    }

    record ConversationFilter(@Pattern(regexp = "OPEN|CLOSED") String lifecycle) {
    }

    record SeqRange(@Min(0) Long beforeSeq, @Min(0) Long afterSeq) {
    }

    /** An enum value as the REST string: UNSPECIFIED stays a word the record's constraint refuses. */
    static String text(ProtocolMessageEnum value, String prefix) {
        if (value.toString().equals("UNRECOGNIZED")) {
            throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, "Unknown enum value");
        }
        return value.toString().substring(prefix.length());
    }

    static com.brewflock.contracts.chat.v1.Inbox inbox(SetupService.Inbox source) {
        var item = com.brewflock.contracts.chat.v1.Inbox.newBuilder()
                .setId(source.id().toString())
                .setWorkspaceId(source.workspaceId().toString())
                .setCode(source.code())
                .setName(source.name())
                .setStatus(InboxStatus.valueOf("INBOX_STATUS_" + source.status()));
        return item.build();
    }

    static com.brewflock.contracts.chat.v1.WidgetSite widgetSite(SetupService.WidgetSite source) {
        var item = com.brewflock.contracts.chat.v1.WidgetSite.newBuilder()
                .setId(source.id().toString())
                .setWorkspaceId(source.workspaceId().toString())
                .setInboxId(source.inboxId().toString())
                .setName(source.name())
                .setPublicKey(source.publicKey())
                .addAllAllowedOrigins(source.allowedOrigins())
                .setAllowAnonymous(source.allowAnonymous())
                .setEnabled(source.enabled());
        return item.build();
    }

    static com.brewflock.contracts.chat.v1.Agent agent(AgentService.Agent source) {
        var item = com.brewflock.contracts.chat.v1.Agent.newBuilder()
                .setUserId(source.userId().toString())
                .setStatus(AgentStatus.valueOf("AGENT_STATUS_" + source.status()))
                .setMaxConcurrent(source.maxConcurrent())
                .setActiveCount(source.activeCount())
                .setReservedCount(source.reservedCount())
                .setConnected(source.connected())
                .addAllInboxIds(source.inboxIds().stream().map(Object::toString).toList());
        return item.build();
    }

    static com.brewflock.contracts.chat.v1.Assignment assignment(AssignmentService.Assignment source) {
        var item = com.brewflock.contracts.chat.v1.Assignment.newBuilder()
                .setId(source.id().toString())
                .setWorkspaceId(source.workspaceId().toString())
                .setInboxId(source.inboxId().toString())
                .setConversationId(source.conversationId().toString())
                .setAgentUserId(source.agentUserId().toString())
                .setStatus(AssignmentStatus.valueOf("ASSIGNMENT_STATUS_" + source.status()))
                .setSource(AssignmentSource.valueOf("ASSIGNMENT_SOURCE_" + source.source()));
        if (source.queueEntryId() != null) {
            item.setQueueEntryId(source.queueEntryId().toString());
        }
        if (source.offeredAt() != null) {
            item.setOfferedAt(GrpcRequests.timestamp(source.offeredAt()));
        }
        if (source.offerExpiresAt() != null) {
            item.setOfferExpiresAt(GrpcRequests.timestamp(source.offerExpiresAt()));
        }
        if (source.acceptedAt() != null) {
            item.setAcceptedAt(GrpcRequests.timestamp(source.acceptedAt()));
        }
        if (source.releasedAt() != null) {
            item.setReleasedAt(GrpcRequests.timestamp(source.releasedAt()));
        }
        if (source.subject() != null) {
            item.setSubject(source.subject());
        }
        if (source.customerDisplayName() != null) {
            item.setCustomerDisplayName(source.customerDisplayName());
        }
        return item.build();
    }

    static com.brewflock.contracts.chat.v1.QueueEntry queueEntry(AssignmentService.QueueEntry source) {
        var item = com.brewflock.contracts.chat.v1.QueueEntry.newBuilder()
                .setId(source.id().toString())
                .setConversationId(source.conversationId().toString())
                .setInboxId(source.inboxId().toString())
                .setStatus(QueueEntryStatus.valueOf("QUEUE_ENTRY_STATUS_" + source.status()))
                .setAttemptCount(source.attemptCount());
        if (source.queuedAt() != null) {
            item.setQueuedAt(GrpcRequests.timestamp(source.queuedAt()));
        }
        if (source.subject() != null) {
            item.setSubject(source.subject());
        }
        if (source.customerDisplayName() != null) {
            item.setCustomerDisplayName(source.customerDisplayName());
        }
        return item.build();
    }

    static com.brewflock.contracts.chat.v1.Customer customer(ConversationService.Customer source) {
        var item = com.brewflock.contracts.chat.v1.Customer.newBuilder()
                .setContactId(source.contactId().toString());
        if (source.displayName() != null) {
            item.setDisplayName(source.displayName());
        }
        return item.build();
    }

    static com.brewflock.contracts.chat.v1.Conversation conversation(ConversationService.StaffConversation source) {
        var item = com.brewflock.contracts.chat.v1.Conversation.newBuilder()
                .setId(source.id().toString())
                .setWorkspaceId(source.workspaceId().toString())
                .setInboxId(source.inboxId().toString())
                .setLifecycle(ConversationLifecycle.valueOf("CONVERSATION_LIFECYCLE_" + source.lifecycle()))
                .setHandlingState(HandlingState.valueOf("HANDLING_STATE_" + source.handlingState()))
                .setLastMessageSeq(source.lastMessageSeq())
                .setPeerLastReadSeq(source.peerLastReadSeq())
                .setPeerLastDeliveredSeq(source.peerLastDeliveredSeq())
                .setVersion(source.version());
        if (source.subject() != null) {
            item.setSubject(source.subject());
        }
        if (source.lastMessageAt() != null) {
            item.setLastMessageAt(GrpcRequests.timestamp(source.lastMessageAt()));
        }
        if (source.createdAt() != null) {
            item.setCreatedAt(GrpcRequests.timestamp(source.createdAt()));
        }
        if (source.closedAt() != null) {
            item.setClosedAt(GrpcRequests.timestamp(source.closedAt()));
        }
        if (source.closeReason() != null) {
            item.setCloseReason(source.closeReason());
        }
        if (source.myLastReadSeq() != null) {
            item.setMyLastReadSeq(source.myLastReadSeq());
        }
        if (source.customer() != null) {
            item.setCustomer(customer(source.customer()));
        }
        if (source.assignedAgentUserId() != null) {
            item.setAssignedAgentUserId(source.assignedAgentUserId().toString());
        }
        return item.build();
    }

    static com.brewflock.contracts.chat.v1.Message message(MessageService.Message source) {
        var item = com.brewflock.contracts.chat.v1.Message.newBuilder()
                .setId(source.id().toString())
                .setConversationId(source.conversationId().toString())
                .setSeq(source.seq())
                .setSenderType(SenderType.valueOf("SENDER_TYPE_" + source.senderType()));
        if (source.participantId() != null) {
            item.setParticipantId(source.participantId().toString());
        }
        if (source.clientMessageId() != null) {
            item.setClientMessageId(source.clientMessageId().toString());
        }
        if (source.body() != null) {
            item.setBody(source.body());
        }
        if (source.createdAt() != null) {
            item.setCreatedAt(GrpcRequests.timestamp(source.createdAt()));
        }
        return item.build();
    }

    private ChatProto() {
    }
}
