package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.platformservice.chat.internal.conversation.CloseAndTransfer;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.StaffConversation;
import com.brewflock.platformservice.chat.internal.conversation.MessageService;
import com.brewflock.platformservice.chat.internal.conversation.MessageService.Message;
import com.brewflock.platformservice.chat.internal.conversation.MessageService.MessagePage;
import com.brewflock.platformservice.chat.internal.conversation.MessageService.DeliveredCursor;
import com.brewflock.platformservice.chat.internal.conversation.Typing;
import com.brewflock.platformservice.chat.internal.conversation.MessageService.ReadCursor;
import com.brewflock.platformservice.chat.internal.web.Payloads.Items;
import com.brewflock.platformservice.chat.internal.web.Payloads.NewMessage;
import com.brewflock.platformservice.chat.internal.web.Payloads.NewDeliveredCursor;
import com.brewflock.platformservice.chat.internal.web.Payloads.TypingSignal;
import com.brewflock.platformservice.chat.internal.web.Payloads.NewReadCursor;
import com.brewflock.platformservice.chat.internal.web.Payloads.Transfer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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

import java.util.UUID;

/** Conversations of a workspace, for its agents and supervisors. */
@RestController
@RequestMapping("/api/v1/chat/workspaces/{workspaceId}/conversations")
@SecurityRequirement(name = "bearer")
class ConversationController {

    private static final String TENANT = "X-Tenant-ID";

    private final ConversationService conversations;
    private final MessageService messages;
    private final CloseAndTransfer lifecycle;
    private final Typing typing;

    ConversationController(ConversationService conversations, MessageService messages, CloseAndTransfer lifecycle,
                           Typing typing) {
        this.typing = typing;
        this.conversations = conversations;
        this.messages = messages;
        this.lifecycle = lifecycle;
    }

    @Operation(summary = "All conversations of the workspace (chat.supervise), newest message first")
    @GetMapping
    Items<StaffConversation> list(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                  @PathVariable UUID workspaceId,
                                  @RequestParam(required = false) @Pattern(regexp = "OPEN|CLOSED") String lifecycle,
                                  @RequestParam(required = false) UUID inboxId,
                                  @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
                                  @RequestParam(required = false) UUID beforeId) {
        return new Items<>(conversations.listForSupervisor(token, tenantId, workspaceId, lifecycle, inboxId, limit,
                beforeId));
    }

    @GetMapping("/{conversationId}")
    StaffConversation get(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                          @PathVariable UUID workspaceId, @PathVariable UUID conversationId) {
        return conversations.getForStaff(token, tenantId, workspaceId, conversationId);
    }

    @Operation(summary = "History (current or former assignee, or chat.supervise)")
    @GetMapping("/{conversationId}/messages")
    MessagePage history(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                        @PathVariable UUID workspaceId, @PathVariable UUID conversationId,
                        @RequestParam(required = false) @Min(0) Long beforeSeq,
                        @RequestParam(required = false) @Min(0) Long afterSeq,
                        @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        Payloads.oneDirection(beforeSeq, afterSeq);
        return messages.historyForStaff(token, tenantId, workspaceId, conversationId, beforeSeq, afterSeq, limit);
    }

    @Operation(summary = "Reply (the assigned agent only)")
    @PostMapping("/{conversationId}/messages")
    ResponseEntity<Message> send(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                 @PathVariable UUID workspaceId, @PathVariable UUID conversationId,
                                 @Valid @RequestBody NewMessage request) {
        var result = messages.sendAsAgent(token, tenantId, workspaceId, conversationId, request.clientMessageId(),
                request.body());
        return Payloads.createdOrReplayed(result.value(), result.created());
    }

    @PutMapping("/{conversationId}/read-cursor")
    ReadCursor read(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                    @PathVariable UUID workspaceId, @PathVariable UUID conversationId,
                    @Valid @RequestBody NewReadCursor request) {
        return messages.readAsAgent(token, tenantId, workspaceId, conversationId, request.lastReadSeq());
    }

    @Operation(summary = "The read cursor's delivered twin: what this agent's client has received (never goes back)")
    @PutMapping("/{conversationId}/delivered-cursor")
    DeliveredCursor delivered(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                              @PathVariable UUID workspaceId, @PathVariable UUID conversationId,
                              @Valid @RequestBody NewDeliveredCursor request) {
        return messages.deliveredAsAgent(token, tenantId, workspaceId, conversationId, request.lastDeliveredSeq());
    }

    @Operation(summary = "Tell the customer the assigned agent is (not) typing; nothing is stored")
    @PostMapping("/{conversationId}/typing")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void typing(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                @PathVariable UUID workspaceId, @PathVariable UUID conversationId,
                @Valid @RequestBody TypingSignal request) {
        typing.fromAgent(token, tenantId, workspaceId, conversationId, request.typing());
    }

    @Operation(summary = "Close (the assigned agent or chat.supervise); closed stays as it is")
    @PostMapping("/{conversationId}/close")
    StaffConversation close(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                            @PathVariable UUID workspaceId, @PathVariable UUID conversationId) {
        return lifecycle.closeAsStaff(token, tenantId, workspaceId, conversationId);
    }

    @Operation(summary = "Queue it in another inbox (the assigned agent or chat.supervise)")
    @PostMapping("/{conversationId}/transfer")
    StaffConversation transfer(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                               @PathVariable UUID workspaceId, @PathVariable UUID conversationId,
                               @Valid @RequestBody Transfer request) {
        return lifecycle.transfer(token, tenantId, workspaceId, conversationId, request.toInboxId());
    }
}
