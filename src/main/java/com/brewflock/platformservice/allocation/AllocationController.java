package com.brewflock.platformservice.allocation;

import com.brewflock.platformservice.tenant.CurrentTenant;
import com.brewflock.platformservice.tenant.HeaderTenantResolver;
import com.brewflock.platformservice.tenant.TenantNotAllowedException;
import com.brewflock.platformservice.tenant.TenantRequiredException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST API for conversation allocation. Every call acts on one tenant, named by the X-Tenant-Key header.
 *
 * Contract testing (Microcks): the request parameter examples of an operation and the response example
 * they belong to share one name, which is how Microcks pairs a request with the response to validate.
 * The values are the ids of the local demo data (tenant default-org).
 */
@RestController
@RequestMapping(value = "/allocation", produces = MediaType.APPLICATION_JSON_VALUE)
@ApiResponse(responseCode = "400", description = "Request rejected, or the X-Tenant-Key header is missing",
        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = @Schema(implementation = AllocationController.ErrorResponse.class)))
@ApiResponse(responseCode = "409", description = "Lost a race with another request; retry",
        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = @Schema(implementation = AllocationController.ErrorResponse.class)))
@ApiResponse(responseCode = "403", description = "Unknown or inactive tenant",
        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = @Schema(implementation = AllocationController.ErrorResponse.class)))
public class AllocationController {
    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final String TENANT_HEADER = HeaderTenantResolver.HEADER;
    private static final String EXAMPLE = "success";
    // assign and unassign use a not-found case as the contract example: their 200 case changes database state
    private static final String NOT_FOUND = "not-found";

    // Ids of the local demo data
    private static final String TENANT = "default-org";
    private static final String INBOX = "11111111-1111-4111-8111-111111111111";
    private static final String AGENT = "aaaaaaa1-0000-4000-8000-000000000001";
    private static final String UNKNOWN = "00000000-0000-4000-8000-000000000000";

    // Example payloads (shown in Swagger UI and used by Microcks)
    private static final String AGENT_JSON = "{\"id\":\"" + AGENT + "\",\"userId\":\"eeeeeee1-0000-4000-8000-000000000001\","
            + "\"availability\":\"ONLINE\",\"activeCount\":0,\"maxActive\":5}";
    private static final String CONVERSATION_NOT_FOUND = "{\"error\":\"Conversation not found\"}";
    private static final String BULK_ASSIGN_OK =
            "{\"assigned_count\":0,\"total_conversations\":0,\"message\":\"Assigned 0 of 0\"}";
    private static final String AVAILABLE_AGENTS_OK = "{\"inboxId\":\"" + INBOX + "\",\"agents\":[" + AGENT_JSON + "]}";
    private static final String STATUS_UPDATE_OK = "{\"agentId\":\"" + AGENT + "\",\"status\":\"ONLINE\"}";
    private static final String QUEUE_OK = "{\"inbox_id\":\"" + INBOX + "\",\"available_agents\":[" + AGENT_JSON
            + "],\"unassigned_conversations\":[],\"queue_length\":0}";

    private final AllocationService allocationService;
    private final AgentAssignmentService agentAssignmentService;

    public AllocationController(AllocationService allocationService, AgentAssignmentService agentAssignmentService) {
        this.allocationService = allocationService;
        this.agentAssignmentService = agentAssignmentService;
    }

    @Operation(summary = "Assign a single conversation to an agent")
    @Parameter(name = TENANT_HEADER, in = ParameterIn.HEADER, required = true, description = "Tenant key",
            examples = @ExampleObject(name = NOT_FOUND, value = TENANT))
    @ApiResponse(responseCode = "200", description = "Assignment result",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = AssignmentResult.class)))
    @ApiResponse(responseCode = "404", description = "Conversation or agent not found",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = ErrorResponse.class),
                    examples = @ExampleObject(name = NOT_FOUND, value = CONVERSATION_NOT_FOUND)))
    @PostMapping("/assign")
    public ResponseEntity<AssignmentResult> assignConversation(
            @Parameter(hidden = true) @CurrentTenant UUID tenantId,
            @Parameter(description = "Conversation id", examples = @ExampleObject(name = NOT_FOUND, value = UNKNOWN))
            @RequestParam UUID conversationId,
            @Parameter(description = "Agent id", examples = @ExampleObject(name = NOT_FOUND, value = AGENT))
            @RequestParam UUID agentId) {
        return ResponseEntity.ok(agentAssignmentService.assignConversation(tenantId, conversationId, agentId));
    }

    @Operation(summary = "Take a conversation away from its agent and free the agent's capacity")
    @Parameter(name = TENANT_HEADER, in = ParameterIn.HEADER, required = true, description = "Tenant key",
            examples = @ExampleObject(name = NOT_FOUND, value = TENANT))
    @ApiResponse(responseCode = "200", description = "Conversation unassigned",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = UnassignResponse.class)))
    @ApiResponse(responseCode = "404", description = "Conversation not found",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = ErrorResponse.class),
                    examples = @ExampleObject(name = NOT_FOUND, value = CONVERSATION_NOT_FOUND)))
    @PostMapping("/unassign")
    public ResponseEntity<UnassignResponse> unassignConversation(
            @Parameter(hidden = true) @CurrentTenant UUID tenantId,
            @Parameter(description = "Conversation id", examples = @ExampleObject(name = NOT_FOUND, value = UNKNOWN))
            @RequestParam UUID conversationId,
            @Parameter(description = "Why the conversation is being unassigned")
            @RequestParam(required = false) String reason) {
        agentAssignmentService.unassignConversation(tenantId, conversationId, reason);
        return ResponseEntity.ok(new UnassignResponse(conversationId, true));
    }

    @Operation(summary = "Distribute waiting conversations of an inbox to the least loaded online agents")
    @Parameter(name = TENANT_HEADER, in = ParameterIn.HEADER, required = true, description = "Tenant key",
            examples = @ExampleObject(name = EXAMPLE, value = TENANT))
    @ApiResponse(responseCode = "200", description = "Bulk assignment result",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = BulkAssignmentResult.class),
                    examples = @ExampleObject(name = EXAMPLE, value = BULK_ASSIGN_OK)))
    @PostMapping("/bulk-assign")
    public ResponseEntity<BulkAssignmentResult> bulkAssignConversations(
            @Parameter(hidden = true) @CurrentTenant UUID tenantId,
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = EXAMPLE, value = INBOX))
            @RequestParam UUID inboxId,
            @Parameter(description = "Maximum number of assignments (1 to 100)",
                    examples = @ExampleObject(name = EXAMPLE, value = "50"))
            @RequestParam(defaultValue = "50") int maxAssignments) {
        return ResponseEntity.ok(allocationService.bulkAssignConversations(tenantId, inboxId, maxAssignments));
    }

    @Operation(summary = "List the agents of an inbox that are online and below capacity")
    @Parameter(name = TENANT_HEADER, in = ParameterIn.HEADER, required = true, description = "Tenant key",
            examples = @ExampleObject(name = EXAMPLE, value = TENANT))
    @ApiResponse(responseCode = "200", description = "Available agents",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = AvailableAgentsResponse.class),
                    examples = @ExampleObject(name = EXAMPLE, value = AVAILABLE_AGENTS_OK)))
    @GetMapping("/available-agents")
    public ResponseEntity<AvailableAgentsResponse> getAvailableAgents(
            @Parameter(hidden = true) @CurrentTenant UUID tenantId,
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = EXAMPLE, value = INBOX))
            @RequestParam UUID inboxId) {
        return ResponseEntity.ok(new AvailableAgentsResponse(inboxId, allocationService.getAvailableAgents(tenantId, inboxId)));
    }

    @Operation(summary = "Set an agent's availability (ONLINE, AWAY, BUSY or OFFLINE)")
    @Parameter(name = TENANT_HEADER, in = ParameterIn.HEADER, required = true, description = "Tenant key",
            examples = @ExampleObject(name = EXAMPLE, value = TENANT))
    @ApiResponse(responseCode = "200", description = "Availability updated",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = StatusUpdateResponse.class),
                    examples = @ExampleObject(name = EXAMPLE, value = STATUS_UPDATE_OK)))
    @ApiResponse(responseCode = "404", description = "Agent not found",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/update-status")
    public ResponseEntity<StatusUpdateResponse> updateAgentStatus(
            @Parameter(hidden = true) @CurrentTenant UUID tenantId,
            @Parameter(description = "Agent id", examples = @ExampleObject(name = EXAMPLE, value = AGENT))
            @RequestParam UUID agentId,
            @Parameter(description = "New availability", examples = @ExampleObject(name = EXAMPLE, value = "ONLINE"))
            @RequestParam Availability status) {
        allocationService.updateAvailability(tenantId, agentId, status);
        return ResponseEntity.ok(new StatusUpdateResponse(agentId, status.name()));
    }

    @Operation(summary = "View the waiting conversations and available agents of an inbox")
    @Parameter(name = TENANT_HEADER, in = ParameterIn.HEADER, required = true, description = "Tenant key",
            examples = @ExampleObject(name = EXAMPLE, value = TENANT))
    @ApiResponse(responseCode = "200", description = "Queue status",
            content = @Content(mediaType = JSON, schema = @Schema(implementation = AllocationQueueStatus.class),
                    examples = @ExampleObject(name = EXAMPLE, value = QUEUE_OK)))
    @GetMapping("/queue")
    public ResponseEntity<AllocationQueueStatus> getQueueStatus(
            @Parameter(hidden = true) @CurrentTenant UUID tenantId,
            @Parameter(description = "Inbox id", examples = @ExampleObject(name = EXAMPLE, value = INBOX))
            @RequestParam UUID inboxId) {
        return ResponseEntity.ok(allocationService.getQueueStatus(tenantId, inboxId));
    }

    // Exception handling: every error has the same JSON shape

    @ExceptionHandler({AllocationException.class, TenantRequiredException.class})
    public ResponseEntity<ErrorResponse> handleRejected(RuntimeException e) {
        return error(HttpStatus.BAD_REQUEST, e);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(ResourceNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e);
    }

    @ExceptionHandler(TenantNotAllowedException.class)
    public ResponseEntity<ErrorResponse> handleTenantNotAllowed(TenantNotAllowedException e) {
        return error(HttpStatus.FORBIDDEN, e);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleBadParameter(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.badRequest().body(new ErrorResponse("Invalid value for parameter " + e.getName()));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(MissingServletRequestParameterException e) {
        return ResponseEntity.badRequest().body(new ErrorResponse("Missing parameter " + e.getParameterName()));
    }

    /** Lost a race with another request (lock, deadlock, version or unique-index conflict). Safe to retry. */
    @ExceptionHandler({ConcurrencyFailureException.class, DataIntegrityViolationException.class})
    public ResponseEntity<ErrorResponse> handleConflict(RuntimeException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("Conflicting update, please retry"));
    }

    private static ResponseEntity<ErrorResponse> error(HttpStatus status, RuntimeException e) {
        return ResponseEntity.status(status).body(new ErrorResponse(e.getMessage()));
    }

    // Response DTOs. Nested here so AllocationHints registers them for the native image.
    public record ErrorResponse(String error) {}
    public record StatusUpdateResponse(UUID agentId, String status) {}
    public record UnassignResponse(UUID conversationId, boolean success) {}
    public record AvailableAgentsResponse(UUID inboxId, List<AgentView> agents) {}
}
