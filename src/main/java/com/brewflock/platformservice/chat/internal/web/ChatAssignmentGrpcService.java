package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.contracts.chat.v1.AcceptAssignmentRequest;
import com.brewflock.contracts.chat.v1.AcceptAssignmentResponse;
import com.brewflock.contracts.chat.v1.ChatAssignmentServiceGrpc;
import com.brewflock.contracts.chat.v1.ClaimQueueEntryRequest;
import com.brewflock.contracts.chat.v1.ClaimQueueEntryResponse;
import com.brewflock.contracts.chat.v1.DeclineAssignmentRequest;
import com.brewflock.contracts.chat.v1.DeclineAssignmentResponse;
import com.brewflock.contracts.chat.v1.ListQueueRequest;
import com.brewflock.contracts.chat.v1.ListQueueResponse;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentService;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.stub.StreamObserver;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/** AssignmentController over gRPC, with the same constraints. */
@Service
// The native binary checks nothing on a validated record it has no hint for
@RegisterReflectionForBinding({ChatProto.Limit.class})
class ChatAssignmentGrpcService extends ChatAssignmentServiceGrpc.ChatAssignmentServiceImplBase {

    private final AssignmentService assignments;
    private final GrpcRequests requests;

    ChatAssignmentGrpcService(AssignmentService assignments, GrpcRequests requests) {
        this.assignments = assignments;
        this.requests = requests;
    }

    @Override
    public void listQueue(ListQueueRequest request, StreamObserver<ListQueueResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var inboxId = requests.id("inbox_id", request.getInboxId());
        var page = requests.valid(new ChatProto.Limit(request.hasLimit() ? request.getLimit() : 50));
        var response = ListQueueResponse.newBuilder();
        assignments.queue(requests.token(), requests.tenant(), workspaceId, inboxId, page.limit()).forEach(item -> response.addItems(ChatProto.queueEntry(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void claimQueueEntry(ClaimQueueEntryRequest request, StreamObserver<ClaimQueueEntryResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var entryId = requests.id("entry_id", request.getEntryId());
        var assignment = assignments.claim(requests.token(), requests.tenant(), workspaceId, entryId);
        GrpcRequests.reply(observer, ClaimQueueEntryResponse.newBuilder().setAssignment(ChatProto.assignment(assignment)).build());
    }

    @Override
    public void acceptAssignment(AcceptAssignmentRequest request, StreamObserver<AcceptAssignmentResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var assignmentId = requests.id("assignment_id", request.getAssignmentId());
        var assignment = assignments.accept(requests.token(), requests.tenant(), workspaceId, assignmentId);
        GrpcRequests.reply(observer, AcceptAssignmentResponse.newBuilder().setAssignment(ChatProto.assignment(assignment)).build());
    }

    @Override
    public void declineAssignment(DeclineAssignmentRequest request, StreamObserver<DeclineAssignmentResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var assignmentId = requests.id("assignment_id", request.getAssignmentId());
        var assignment = assignments.decline(requests.token(), requests.tenant(), workspaceId, assignmentId);
        GrpcRequests.reply(observer, DeclineAssignmentResponse.newBuilder().setAssignment(ChatProto.assignment(assignment)).build());
    }
}
