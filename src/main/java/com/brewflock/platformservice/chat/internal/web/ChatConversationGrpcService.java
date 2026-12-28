package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.contracts.chat.v1.ChatConversationServiceGrpc;
import com.brewflock.contracts.chat.v1.CloseConversationRequest;
import com.brewflock.contracts.chat.v1.CloseConversationResponse;
import com.brewflock.contracts.chat.v1.GetConversationRequest;
import com.brewflock.contracts.chat.v1.GetConversationResponse;
import com.brewflock.contracts.chat.v1.ListConversationsRequest;
import com.brewflock.contracts.chat.v1.ListConversationsResponse;
import com.brewflock.contracts.chat.v1.ListMessagesRequest;
import com.brewflock.contracts.chat.v1.ListMessagesResponse;
import com.brewflock.contracts.chat.v1.SendMessageRequest;
import com.brewflock.contracts.chat.v1.SendMessageResponse;
import com.brewflock.contracts.chat.v1.SetDeliveredCursorRequest;
import com.brewflock.contracts.chat.v1.SetDeliveredCursorResponse;
import com.brewflock.contracts.chat.v1.SetReadCursorRequest;
import com.brewflock.contracts.chat.v1.SetReadCursorResponse;
import com.brewflock.contracts.chat.v1.SetTypingRequest;
import com.brewflock.contracts.chat.v1.SetTypingResponse;
import com.brewflock.contracts.chat.v1.TransferConversationRequest;
import com.brewflock.contracts.chat.v1.TransferConversationResponse;
import com.brewflock.platformservice.chat.internal.conversation.CloseAndTransfer;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService;
import com.brewflock.platformservice.chat.internal.conversation.MessageService;
import com.brewflock.platformservice.chat.internal.conversation.Typing;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** ConversationController over gRPC, with the same constraints. */
@Service
// The native binary checks nothing on a validated record it has no hint for
@RegisterReflectionForBinding({ChatProto.Limit.class,
        ChatProto.ConversationFilter.class,
        ChatProto.SeqRange.class,
        Payloads.NewMessage.class,
        Payloads.NewReadCursor.class,
        Payloads.NewDeliveredCursor.class,
        Payloads.TypingSignal.class,
        Payloads.Transfer.class})
class ChatConversationGrpcService extends ChatConversationServiceGrpc.ChatConversationServiceImplBase {

    private final ConversationService conversations;
    private final MessageService messages;
    private final CloseAndTransfer lifecycle;
    private final Typing typing;
    private final GrpcRequests requests;

    ChatConversationGrpcService(ConversationService conversations, MessageService messages, CloseAndTransfer lifecycle, Typing typing, GrpcRequests requests) {
        this.conversations = conversations;
        this.messages = messages;
        this.lifecycle = lifecycle;
        this.typing = typing;
        this.requests = requests;
    }

    @Override
    public void listConversations(ListConversationsRequest request, StreamObserver<ListConversationsResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var filter = requests.valid(new ChatProto.ConversationFilter(request.hasLifecycle()
                ? ChatProto.text(request.getLifecycle(), "CONVERSATION_LIFECYCLE_") : null));
        var page = requests.valid(new ChatProto.Limit(request.hasLimit() ? request.getLimit() : 50));
        var inboxId = request.hasInboxId() ? requests.id("inbox_id", request.getInboxId()) : null;
        var beforeId = request.hasBeforeId() ? requests.id("before_id", request.getBeforeId()) : null;
        var response = ListConversationsResponse.newBuilder();
        conversations.listForSupervisor(requests.token(), requests.tenant(), workspaceId, filter.lifecycle(),
                inboxId, page.limit(), beforeId).forEach(item -> response.addItems(ChatProto.conversation(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void getConversation(GetConversationRequest request, StreamObserver<GetConversationResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var conversationId = requests.id("conversation_id", request.getConversationId());
        var conversation = conversations.getForStaff(requests.token(), requests.tenant(), workspaceId, conversationId);
        GrpcRequests.reply(observer, GetConversationResponse.newBuilder().setConversation(ChatProto.conversation(conversation)).build());
    }

    @Override
    public void listMessages(ListMessagesRequest request, StreamObserver<ListMessagesResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var conversationId = requests.id("conversation_id", request.getConversationId());
        var range = requests.valid(new ChatProto.SeqRange(request.hasBeforeSeq() ? request.getBeforeSeq() : null,
                request.hasAfterSeq() ? request.getAfterSeq() : null));
        var size = requests.valid(new ChatProto.Limit(request.hasLimit() ? request.getLimit() : 50));
        try {
            Payloads.oneDirection(range.beforeSeq(), range.afterSeq());
        } catch (ResponseStatusException e) {
            throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, e.getReason());
        }
        var page = messages.historyForStaff(requests.token(), requests.tenant(), workspaceId, conversationId, range.beforeSeq(), range.afterSeq(),
                size.limit());
        var response = ListMessagesResponse.newBuilder()
                .setLastMessageSeq(page.lastMessageSeq()).setHasMore(page.hasMore());
        page.items().forEach(item -> response.addItems(ChatProto.message(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void sendMessage(SendMessageRequest request, StreamObserver<SendMessageResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var conversationId = requests.id("conversation_id", request.getConversationId());
        var body = requests.valid(new Payloads.NewMessage(
                requests.id("client_message_id", request.getClientMessageId()), request.getBody()));
        var result = messages.sendAsAgent(requests.token(), requests.tenant(), workspaceId, conversationId, body.clientMessageId(), body.body());
        GrpcRequests.reply(observer, SendMessageResponse.newBuilder()
                .setMessage(ChatProto.message(result.value())).setCreated(result.created()).build());
    }

    @Override
    public void setReadCursor(SetReadCursorRequest request, StreamObserver<SetReadCursorResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var conversationId = requests.id("conversation_id", request.getConversationId());
        var body = requests.valid(new Payloads.NewReadCursor(
                request.hasLastReadSeq() ? request.getLastReadSeq() : null));
        var cursor = messages.readAsAgent(requests.token(), requests.tenant(), workspaceId, conversationId, body.lastReadSeq());
        GrpcRequests.reply(observer, SetReadCursorResponse.newBuilder()
                .setConversationId(cursor.conversationId().toString()).setLastReadSeq(cursor.lastReadSeq()).build());
    }

    @Override
    public void setDeliveredCursor(SetDeliveredCursorRequest request, StreamObserver<SetDeliveredCursorResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var conversationId = requests.id("conversation_id", request.getConversationId());
        var body = requests.valid(new Payloads.NewDeliveredCursor(
                request.hasLastDeliveredSeq() ? request.getLastDeliveredSeq() : null));
        var cursor = messages.deliveredAsAgent(requests.token(), requests.tenant(), workspaceId, conversationId, body.lastDeliveredSeq());
        GrpcRequests.reply(observer, SetDeliveredCursorResponse.newBuilder()
                .setConversationId(cursor.conversationId().toString())
                .setLastDeliveredSeq(cursor.lastDeliveredSeq()).build());
    }

    @Override
    public void setTyping(SetTypingRequest request, StreamObserver<SetTypingResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var conversationId = requests.id("conversation_id", request.getConversationId());
        var body = requests.valid(new Payloads.TypingSignal(request.hasTyping() ? request.getTyping() : null));
        typing.fromAgent(requests.token(), requests.tenant(), workspaceId, conversationId, body.typing());
        GrpcRequests.reply(observer, SetTypingResponse.newBuilder().build());
    }

    @Override
    public void closeConversation(CloseConversationRequest request, StreamObserver<CloseConversationResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var conversationId = requests.id("conversation_id", request.getConversationId());
        var conversation = lifecycle.closeAsStaff(requests.token(), requests.tenant(), workspaceId, conversationId);
        GrpcRequests.reply(observer, CloseConversationResponse.newBuilder().setConversation(ChatProto.conversation(conversation)).build());
    }

    @Override
    public void transferConversation(TransferConversationRequest request, StreamObserver<TransferConversationResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var conversationId = requests.id("conversation_id", request.getConversationId());
        var body = requests.valid(new Payloads.Transfer(requests.id("to_inbox_id", request.getToInboxId())));
        var conversation = lifecycle.transfer(requests.token(), requests.tenant(), workspaceId, conversationId, body.toInboxId());
        GrpcRequests.reply(observer, TransferConversationResponse.newBuilder().setConversation(ChatProto.conversation(conversation)).build());
    }
}
