package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AgentAssignmentService;
import com.brewflock.platformservice.allocation.AllocationService;
import com.brewflock.platformservice.allocation.AssignmentResult;
import com.brewflock.platformservice.allocation.Availability;
import com.brewflock.platformservice.tenant.CurrentTenant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * The agent's API. Real authentication is deferred, so the caller names itself in X-Agent-Id, and
 * that is accepted only when app.chat.local-identities is switched on (off by default).
 */
@RestController
@RequestMapping("/chat/agent")
class AgentController {
    static final String AGENT = "X-Agent-Id";

    private final ChatProperties properties;
    private final ConversationService conversations;
    private final AllocationService allocation;
    private final AgentAssignmentService assignments;
    private final RealtimeTokens tokens;

    AgentController(ChatProperties properties, ConversationService conversations, AllocationService allocation,
                    AgentAssignmentService assignments, RealtimeTokens tokens) {
        this.properties = properties;
        this.conversations = conversations;
        this.allocation = allocation;
        this.assignments = assignments;
        this.tokens = tokens;
    }

    enum Visibility { PUBLIC, INTERNAL }

    record StatusRequest(@NotNull Availability availability) {}

    record SendRequest(@NotBlank @Size(max = 4000) @Pattern(regexp = VisitorController.NO_NUL) String content, @NotNull UUID clientMessageId,
                       Visibility visibility) {}

    @GetMapping("/me")
    ChatStore.Agent me(@CurrentTenant UUID tenantId, @RequestHeader(value = AGENT, required = false) String agent) {
        return conversations.agent(tenantId, identity(agent));
    }

    @PutMapping("/status")
    ChatStore.Agent status(@CurrentTenant UUID tenantId, @RequestHeader(value = AGENT, required = false) String agent,
                           @Valid @RequestBody StatusRequest request) {
        UUID agentId = identity(agent);
        allocation.updateAvailability(tenantId, agentId, request.availability());
        return conversations.agent(tenantId, agentId);
    }

    @GetMapping("/queue")
    List<ChatStore.Conversation> queue(@CurrentTenant UUID tenantId,
                                       @RequestHeader(value = AGENT, required = false) String agent,
                                       @RequestParam(name = "limit", defaultValue = "100") int limit) {
        return conversations.queue(tenantId, identity(agent), Math.clamp(limit, 1, 100));
    }

    @GetMapping("/conversations")
    List<ChatStore.Conversation> assigned(@CurrentTenant UUID tenantId,
                                          @RequestHeader(value = AGENT, required = false) String agent,
                                          @RequestParam(name = "limit", defaultValue = "100") int limit) {
        return conversations.assigned(tenantId, identity(agent), Math.clamp(limit, 1, 100));
    }

    @PostMapping("/conversations/{id}/claim")
    AssignmentResult claim(@CurrentTenant UUID tenantId, @RequestHeader(value = AGENT, required = false) String agent,
                           @PathVariable UUID id) {
        return assignments.assignConversation(tenantId, id, identity(agent));
    }

    @GetMapping("/conversations/{id}/messages")
    List<ChatStore.Message> messages(@CurrentTenant UUID tenantId,
                                     @RequestHeader(value = AGENT, required = false) String agent,
                                     @PathVariable UUID id,
                                     @RequestParam(name = "after", defaultValue = "0") long after,
                                     @RequestParam(name = "limit", defaultValue = "200") int limit) {
        return conversations.agentHistory(tenantId, identity(agent), id, after, Math.clamp(limit, 1, 200));
    }

    @PostMapping("/conversations/{id}/messages")
    ChatStore.Message send(@CurrentTenant UUID tenantId, @RequestHeader(value = AGENT, required = false) String agent,
                           @PathVariable UUID id, @Valid @RequestBody SendRequest request) {
        Visibility visibility = request.visibility() == null ? Visibility.PUBLIC : request.visibility();
        return conversations.agentSend(tenantId, identity(agent), id, request.content(), request.clientMessageId(),
                visibility.name());
    }

    @PostMapping("/conversations/{id}/resolve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resolve(@CurrentTenant UUID tenantId, @RequestHeader(value = AGENT, required = false) String agent,
                 @PathVariable UUID id) {
        conversations.resolve(tenantId, identity(agent), id);
    }

    @GetMapping("/realtime-token")
    VisitorController.TokenResponse realtimeToken(@CurrentTenant UUID tenantId,
                                                  @RequestHeader(value = AGENT, required = false) String agent) {
        UUID agentId = identity(agent);
        conversations.agent(tenantId, agentId);
        return new VisitorController.TokenResponse(tokens.sign("agent:" + agentId,
                List.of(ChatEvents.agentChannel(agentId), ChatEvents.staffChannel(tenantId))),
                RealtimeTokens.LIFETIME_SECONDS);
    }

    private UUID identity(String header) {
        if (!properties.localIdentities()) {
            throw new ChatForbiddenException("Agent sign-in is not available");
        }
        try {
            return UUID.fromString(header);
        } catch (IllegalArgumentException | NullPointerException _) {
            throw new ChatForbiddenException("Missing or invalid " + AGENT + " header");
        }
    }
}
