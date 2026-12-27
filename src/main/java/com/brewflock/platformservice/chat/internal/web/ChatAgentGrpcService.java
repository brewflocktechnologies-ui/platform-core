package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.contracts.chat.v1.ChatAgentServiceGrpc;
import com.brewflock.contracts.chat.v1.DisconnectRequest;
import com.brewflock.contracts.chat.v1.DisconnectResponse;
import com.brewflock.contracts.chat.v1.EnrolAgentRequest;
import com.brewflock.contracts.chat.v1.EnrolAgentResponse;
import com.brewflock.contracts.chat.v1.GetMyAgentRequest;
import com.brewflock.contracts.chat.v1.GetMyAgentResponse;
import com.brewflock.contracts.chat.v1.HeartbeatRequest;
import com.brewflock.contracts.chat.v1.HeartbeatResponse;
import com.brewflock.contracts.chat.v1.ListAgentsRequest;
import com.brewflock.contracts.chat.v1.ListAgentsResponse;
import com.brewflock.contracts.chat.v1.ListMyConversationsRequest;
import com.brewflock.contracts.chat.v1.ListMyConversationsResponse;
import com.brewflock.contracts.chat.v1.ListMyOffersRequest;
import com.brewflock.contracts.chat.v1.ListMyOffersResponse;
import com.brewflock.contracts.chat.v1.SetInboxAgentRequest;
import com.brewflock.contracts.chat.v1.SetInboxAgentResponse;
import com.brewflock.contracts.chat.v1.SetMyStatusRequest;
import com.brewflock.contracts.chat.v1.SetMyStatusResponse;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentService;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService;
import com.brewflock.platformservice.chat.internal.workforce.AgentService;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.stub.StreamObserver;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/** AgentController over gRPC, with the same constraints. */
@Service
// The native binary checks nothing on a validated record it has no hint for
@RegisterReflectionForBinding({Payloads.AgentStatus.class,
        Payloads.AgentCapacity.class,
        Payloads.InboxMembership.class})
class ChatAgentGrpcService extends ChatAgentServiceGrpc.ChatAgentServiceImplBase {

    private final AgentService agents;
    private final AssignmentService assignments;
    private final ConversationService conversations;
    private final GrpcRequests requests;

    ChatAgentGrpcService(AgentService agents, AssignmentService assignments, ConversationService conversations, GrpcRequests requests) {
        this.agents = agents;
        this.assignments = assignments;
        this.conversations = conversations;
        this.requests = requests;
    }

    @Override
    public void getMyAgent(GetMyAgentRequest request, StreamObserver<GetMyAgentResponse> observer) {
        GrpcRequests.reply(observer, GetMyAgentResponse.newBuilder()
                .setAgent(ChatProto.agent(agents.me(requests.token(), requests.tenant()))).build());
    }

    @Override
    public void setMyStatus(SetMyStatusRequest request, StreamObserver<SetMyStatusResponse> observer) {
        var body = requests.valid(new Payloads.AgentStatus(ChatProto.text(request.getStatus(), "AGENT_STATUS_")));
        var agent = agents.setStatus(requests.token(), requests.tenant(), body.status());
        GrpcRequests.reply(observer, SetMyStatusResponse.newBuilder().setAgent(ChatProto.agent(agent)).build());
    }

    @Override
    public void heartbeat(HeartbeatRequest request, StreamObserver<HeartbeatResponse> observer) {
        var clientSessionId = requests.id("client_session_id", request.getClientSessionId());
        var lease = agents.heartbeat(requests.token(), requests.tenant(), clientSessionId);
        GrpcRequests.reply(observer, HeartbeatResponse.newBuilder()
                .setClientSessionId(lease.clientSessionId().toString())
                .setLeaseExpiresAt(GrpcRequests.timestamp(lease.leaseExpiresAt())).build());
    }

    @Override
    public void disconnect(DisconnectRequest request, StreamObserver<DisconnectResponse> observer) {
        var clientSessionId = requests.id("client_session_id", request.getClientSessionId());
        agents.disconnect(requests.token(), requests.tenant(), clientSessionId);
        GrpcRequests.reply(observer, DisconnectResponse.newBuilder().build());
    }

    @Override
    public void listMyOffers(ListMyOffersRequest request, StreamObserver<ListMyOffersResponse> observer) {
        var response = ListMyOffersResponse.newBuilder();
        assignments.offers(requests.token(), requests.tenant()).forEach(item -> response.addItems(ChatProto.assignment(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void listMyConversations(ListMyConversationsRequest request, StreamObserver<ListMyConversationsResponse> observer) {
        var response = ListMyConversationsResponse.newBuilder();
        conversations.listAssignedToMe(requests.token(), requests.tenant()).forEach(item -> response.addItems(ChatProto.conversation(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void enrolAgent(EnrolAgentRequest request, StreamObserver<EnrolAgentResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var userId = requests.id("user_id", request.getUserId());
        var body = requests.valid(new Payloads.AgentCapacity(
                request.hasMaxConcurrent() ? request.getMaxConcurrent() : null));
        var agent = agents.enrol(requests.token(), requests.tenant(), workspaceId, userId, body.maxConcurrent());
        GrpcRequests.reply(observer, EnrolAgentResponse.newBuilder().setAgent(ChatProto.agent(agent)).build());
    }

    @Override
    public void listAgents(ListAgentsRequest request, StreamObserver<ListAgentsResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var response = ListAgentsResponse.newBuilder();
        agents.list(requests.token(), requests.tenant(), workspaceId).forEach(item -> response.addItems(ChatProto.agent(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void setInboxAgent(SetInboxAgentRequest request, StreamObserver<SetInboxAgentResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var inboxId = requests.id("inbox_id", request.getInboxId());
        var userId = requests.id("user_id", request.getUserId());
        var body = requests.valid(new Payloads.InboxMembership(
                request.hasEnabled() ? request.getEnabled() : null));
        var agent = agents.setInbox(requests.token(), requests.tenant(), workspaceId, inboxId, userId, body.enabled());
        GrpcRequests.reply(observer, SetInboxAgentResponse.newBuilder().setAgent(ChatProto.agent(agent)).build());
    }
}
