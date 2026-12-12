package com.brewflock.platformservice.allocation;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST API for conversation allocation
 *
 * Contract testing (Microcks): every request parameter example and its response example share the
 * name EXAMPLE, which is how Microcks pairs a request with the response it should validate.
 * The values use the seed data of the k6 script (inbox 1, agents 900001 to 900003).
 */
@RestController
@RequestMapping(value = "/allocation", produces = MediaType.APPLICATION_JSON_VALUE)
public class AllocationController {
    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final String EXAMPLE = "success";
    // assign uses its rejected case as the contract example: the 200 case depends on database state
    private static final String REJECTED = "rejected";

    // Example payloads (shown in Swagger UI and used by Microcks)
    private static final String AGENT_JSON = """
            {"id":900001,"agentId":"agent-900001","name":"Agent 900001","inboxId":1,"status":"ONLINE",\
            "lastActivityAt":"2026-12-09T12:00:00","createdAt":"2026-12-09T10:00:00",\
            "updatedAt":"2026-12-09T12:00:00","version":0}""";
    private static final String ASSIGN_REJECTED =
            "{\"error\":\"Conversation already assigned or not in unassigned state\"}";
    private static final String BULK_ASSIGN_OK =
            "{\"assigned_count\":0,\"total_conversations\":0,\"message\":\"Assigned 0 of 0\"}";
    private static final String AVAILABLE_AGENTS_OK = "{\"inboxId\":1,\"agents\":[" + AGENT_JSON + "]}";
    private static final String STATUS_UPDATE_OK = "{\"agentId\":900001,\"status\":\"ONLINE\"}";
    private static final String QUEUE_OK = "{\"inbox_id\":1,\"available_agents\":[" + AGENT_JSON
            + "],\"unassigned_conversations\":[],\"queue_length\":0}";
    private static final String HEARTBEAT_OK = "{\"agentId\":900001,\"success\":true}";

    private final AllocationService allocationService;
    private final AgentAssignmentService agentAssignmentService;
    private final AgentRepository agentRepository;
    private final OnlineStatusTracker onlineStatusTracker;

    public AllocationController(AllocationService allocationService,
                                AgentAssignmentService agentAssignmentService,
                                AgentRepository agentRepository,
                                OnlineStatusTracker onlineStatusTracker) {
        this.allocationService = allocationService;
        this.agentAssignmentService = agentAssignmentService;
        this.agentRepository = agentRepository;
        this.onlineStatusTracker = onlineStatusTracker;
    }

    /**
     * POST /allocation/assign - Assign single conversation to agent
     */
    @Operation(summary = "Assign a single conversation to an agent")
    @ApiResponse(responseCode = "200", description = "Assignment result",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = AssignmentResult.class)))
    @ApiResponse(responseCode = "400", description = "Assignment rejected",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = ErrorResponse.class),
                    examples = @ExampleObject(name = REJECTED, value = ASSIGN_REJECTED)))
    @PostMapping("/assign")
    public ResponseEntity<AssignmentResult> assignConversation(
            @Parameter(description = "Conversation id", examples = @ExampleObject(name = REJECTED, value = "999999999"))
            @RequestParam Long conversationId,
            @Parameter(description = "Agent id", examples = @ExampleObject(name = REJECTED, value = "900001"))
            @RequestParam Long agentId,
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = REJECTED, value = "1"))
            @RequestParam Long inboxId) throws AllocationException {
        AssignmentResult result = agentAssignmentService.assignConversation(conversationId, agentId, inboxId);
        return ResponseEntity.ok(result);
    }

    /**
     * POST /allocation/bulk-assign - Bulk assign unassigned conversations
     */
    @Operation(summary = "Bulk assign unassigned conversations")
    @ApiResponse(responseCode = "200", description = "Bulk assignment result",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = BulkAssignmentResult.class),
                    examples = @ExampleObject(name = EXAMPLE, value = BULK_ASSIGN_OK)))
    @PostMapping("/bulk-assign")
    public ResponseEntity<BulkAssignmentResult> bulkAssignConversations(
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = EXAMPLE, value = "1"))
            @RequestParam Long inboxId,
            @Parameter(description = "Maximum number of assignments", examples = @ExampleObject(name = EXAMPLE, value = "50"))
            @RequestParam(defaultValue = "50") int maxAssignments) {
        BulkAssignmentResult result = allocationService.bulkAssignConversations(inboxId, maxAssignments);
        return ResponseEntity.ok(result);
    }

    /**
     * GET /allocation/available-agents - Get list of available agents
     */
    @Operation(summary = "List the available (online) agents of an inbox")
    @ApiResponse(responseCode = "200", description = "Available agents",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = AvailableAgentsResponse.class),
                    examples = @ExampleObject(name = EXAMPLE, value = AVAILABLE_AGENTS_OK)))
    @GetMapping("/available-agents")
    public ResponseEntity<AvailableAgentsResponse> getAvailableAgents(
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = EXAMPLE, value = "1"))
            @RequestParam Long inboxId) {
        List<Agent> availableAgents = allocationService.getAvailableAgents(inboxId);
        return ResponseEntity.ok(new AvailableAgentsResponse(inboxId, availableAgents));
    }

    /**
     * POST /allocation/update-status - Update agent status (online/busy/offline)
     */
    @Operation(summary = "Update an agent's status (ONLINE, BUSY or OFFLINE)")
    @ApiResponse(responseCode = "200", description = "Status updated",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = StatusUpdateResponse.class),
                    examples = @ExampleObject(name = EXAMPLE, value = STATUS_UPDATE_OK)))
    @ApiResponse(responseCode = "404", description = "Agent not found",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/update-status")
    public ResponseEntity<StatusUpdateResponse> updateAgentStatus(
            @Parameter(description = "Agent id", examples = @ExampleObject(name = EXAMPLE, value = "900001"))
            @RequestParam Long agentId,
            @Parameter(description = "New status", examples = @ExampleObject(name = EXAMPLE, value = "ONLINE"))
            @RequestParam AgentStatus status,
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = EXAMPLE, value = "1"))
            @RequestParam Long inboxId) {
        Agent agent = agentRepository.findById(agentId)
                .orElseThrow(AgentNotFoundException::new);

        agent.setStatus(status);
        agentRepository.save(agent);

        // Update presence tracking in Redis
        if (status == AgentStatus.ONLINE) {
            onlineStatusTracker.recordHeartbeat(agentId, inboxId);
        } else if (status == AgentStatus.OFFLINE) {
            onlineStatusTracker.removeAgent(agentId, inboxId);
        }

        return ResponseEntity.ok(new StatusUpdateResponse(agentId, status.name()));
    }

    /**
     * GET /allocation/queue - View round-robin queue
     */
    @Operation(summary = "View the round-robin queue of an inbox")
    @ApiResponse(responseCode = "200", description = "Queue status",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = AllocationQueueStatus.class),
                    examples = @ExampleObject(name = EXAMPLE, value = QUEUE_OK)))
    @GetMapping("/queue")
    public ResponseEntity<AllocationQueueStatus> getQueueStatus(
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = EXAMPLE, value = "1"))
            @RequestParam Long inboxId) {
        AllocationQueueStatus queueStatus = allocationService.getQueueStatus(inboxId);
        return ResponseEntity.ok(queueStatus);
    }

    /**
     * POST /allocation/heartbeat - Send agent heartbeat
     */
    @Operation(summary = "Send an agent heartbeat")
    @ApiResponse(responseCode = "200", description = "Heartbeat recorded",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = HeartbeatResponse.class),
                    examples = @ExampleObject(name = EXAMPLE, value = HEARTBEAT_OK)))
    @ApiResponse(responseCode = "404", description = "Agent not found",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/heartbeat")
    public ResponseEntity<HeartbeatResponse> agentHeartbeat(
            @Parameter(description = "Agent id", examples = @ExampleObject(name = EXAMPLE, value = "900001"))
            @RequestParam Long agentId,
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = EXAMPLE, value = "1"))
            @RequestParam Long inboxId) {
        Agent agent = agentRepository.findById(agentId)
                .orElseThrow(AgentNotFoundException::new);

        if (agent.getStatus() != AgentStatus.OFFLINE) {
            onlineStatusTracker.recordHeartbeat(agentId, inboxId);
        }

        return ResponseEntity.ok(new HeartbeatResponse(agentId, true));
    }

    // Exception handling (keeps the same JSON error shape as before)

    @ExceptionHandler(AllocationException.class)
    public ResponseEntity<ErrorResponse> handleAllocationException(AllocationException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse(e.getMessage()));
    }

    @ExceptionHandler(AgentNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleAgentNotFound(AgentNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse(e.getMessage()));
    }

    static class AgentNotFoundException extends RuntimeException {
        AgentNotFoundException() {
            super("Agent not found");
        }
    }

    // Response DTOs
    public record ErrorResponse(String error) {}
    public record StatusUpdateResponse(Long agentId, String status) {}
    public record HeartbeatResponse(Long agentId, boolean success) {}
    public record AvailableAgentsResponse(Long inboxId, List<Agent> agents) {}
}