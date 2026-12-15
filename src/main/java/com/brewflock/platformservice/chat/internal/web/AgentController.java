package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.platformservice.chat.internal.assignment.AssignmentService;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentService.Assignment;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.StaffConversation;
import com.brewflock.platformservice.chat.internal.web.Payloads.AgentCapacity;
import com.brewflock.platformservice.chat.internal.web.Payloads.AgentStatus;
import com.brewflock.platformservice.chat.internal.web.Payloads.InboxMembership;
import com.brewflock.platformservice.chat.internal.web.Payloads.Items;
import com.brewflock.platformservice.chat.internal.workforce.AgentService;
import com.brewflock.platformservice.chat.internal.workforce.AgentService.Agent;
import com.brewflock.platformservice.chat.internal.workforce.AgentService.Lease;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Agents: themselves under /agents/me, and their setup in a workspace (chat.configure). */
@RestController
@RequestMapping("/api/v1/chat")
@SecurityRequirement(name = "bearer")
class AgentController {

    private static final String TENANT = "X-Tenant-ID";

    private final AgentService agents;
    private final AssignmentService assignments;
    private final ConversationService conversations;

    AgentController(AgentService agents, AssignmentService assignments, ConversationService conversations) {
        this.agents = agents;
        this.assignments = assignments;
        this.conversations = conversations;
    }

    @GetMapping("/agents/me")
    Agent me(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId) {
        return agents.me(token, tenantId);
    }

    @Operation(summary = "Only AVAILABLE agents get offers or may claim")
    @PutMapping("/agents/me/status")
    Agent status(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                 @Valid @RequestBody AgentStatus request) {
        return agents.setStatus(token, tenantId, request.status());
    }

    @Operation(summary = "Heartbeat, every 15 s, one per browser tab")
    @PutMapping("/agents/me/sessions/{clientSessionId}")
    Lease heartbeat(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                    @PathVariable UUID clientSessionId) {
        return agents.heartbeat(token, tenantId, clientSessionId);
    }

    @DeleteMapping("/agents/me/sessions/{clientSessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void disconnect(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                    @PathVariable UUID clientSessionId) {
        agents.disconnect(token, tenantId, clientSessionId);
    }

    @GetMapping("/agents/me/offers")
    Items<Assignment> offers(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId) {
        return new Items<>(assignments.offers(token, tenantId));
    }

    @GetMapping("/agents/me/conversations")
    Items<StaffConversation> mine(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId) {
        return new Items<>(conversations.listAssignedToMe(token, tenantId));
    }

    @Operation(summary = "Enrol a workspace member as agent, or change their capacity")
    @PutMapping("/workspaces/{workspaceId}/agents/{userId}")
    Agent enrol(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                @PathVariable UUID workspaceId, @PathVariable UUID userId,
                @Valid @RequestBody AgentCapacity request) {
        return agents.enrol(token, tenantId, workspaceId, userId, request.maxConcurrent());
    }

    @Operation(summary = "The workspace's agents (chat.configure or chat.supervise)")
    @GetMapping("/workspaces/{workspaceId}/agents")
    Items<Agent> list(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                      @PathVariable UUID workspaceId) {
        return new Items<>(agents.list(token, tenantId, workspaceId));
    }

    @PutMapping("/workspaces/{workspaceId}/inboxes/{inboxId}/agents/{userId}")
    Agent inbox(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                @PathVariable UUID workspaceId, @PathVariable UUID inboxId, @PathVariable UUID userId,
                @Valid @RequestBody InboxMembership request) {
        return agents.setInbox(token, tenantId, workspaceId, inboxId, userId, request.enabled());
    }
}
