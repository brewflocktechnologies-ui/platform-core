package com.brewflock.platformservice.chat.internal;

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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** The website visitor's API. Starting a conversation is anonymous; everything after needs its token. */
@RestController
@RequestMapping("/chat/visitor/conversations")
class VisitorController {
    static final String TOKEN = "X-Visitor-Token";

    private final ConversationService conversations;
    private final RealtimeTokens tokens;

    VisitorController(ConversationService conversations, RealtimeTokens tokens) {
        this.conversations = conversations;
        this.tokens = tokens;
    }

    /** PostgreSQL text cannot hold NUL, so it is refused as bad input. */
    static final String NO_NUL = "[^\\x00]*";

    record StartRequest(@NotNull UUID inboxId,
                        @NotBlank @Size(max = 100) @Pattern(regexp = NO_NUL) String displayName,
                        @NotBlank @Size(max = 4000) @Pattern(regexp = NO_NUL) String message,
                        @NotNull UUID clientMessageId) {}

    record SendRequest(@NotBlank @Size(max = 4000) @Pattern(regexp = NO_NUL) String content, @NotNull UUID clientMessageId) {}

    record TokenResponse(String token, int expiresInSeconds) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ConversationService.Started start(@CurrentTenant UUID tenantId, @Valid @RequestBody StartRequest request) {
        return conversations.start(tenantId, request.inboxId(), request.displayName().strip(), request.message(),
                request.clientMessageId());
    }

    @GetMapping("/{id}")
    ConversationService.VisitorConversation conversation(@CurrentTenant UUID tenantId, @PathVariable UUID id,
                                        @RequestHeader(value = TOKEN, required = false) String token) {
        return conversations.visitorConversation(tenantId, required(token), id);
    }

    @GetMapping("/{id}/messages")
    List<ConversationService.VisitorMessage> messages(@CurrentTenant UUID tenantId, @PathVariable UUID id,
                                     @RequestHeader(value = TOKEN, required = false) String token,
                                     @RequestParam(name = "after", defaultValue = "0") long after,
                                     @RequestParam(name = "limit", defaultValue = "200") int limit) {
        return conversations.visitorHistory(tenantId, required(token), id, after, Math.clamp(limit, 1, 200));
    }

    @PostMapping("/{id}/messages")
    ConversationService.VisitorMessage send(@CurrentTenant UUID tenantId, @PathVariable UUID id,
                           @RequestHeader(value = TOKEN, required = false) String token,
                           @Valid @RequestBody SendRequest request) {
        return conversations.visitorSend(tenantId, required(token), id, request.content(), request.clientMessageId());
    }

    @GetMapping("/{id}/realtime-token")
    TokenResponse realtimeToken(@CurrentTenant UUID tenantId, @PathVariable UUID id,
                                @RequestHeader(value = TOKEN, required = false) String token) {
        conversations.visitorConversation(tenantId, required(token), id);
        return new TokenResponse(tokens.sign("visitor:" + id, List.of(ChatEvents.visitorChannel(id))),
                RealtimeTokens.LIFETIME_SECONDS);
    }

    private static String required(String token) {
        if (token == null || token.isBlank()) {
            throw new ChatForbiddenException("Missing " + TOKEN + " header");
        }
        return token;
    }
}
