package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.platformservice.chat.internal.conversation.CloseAndTransfer;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService;
import com.brewflock.platformservice.chat.internal.conversation.ConversationService.Conversation;
import com.brewflock.platformservice.chat.internal.conversation.MessageService;
import com.brewflock.platformservice.chat.internal.conversation.MessageService.Message;
import com.brewflock.platformservice.chat.internal.conversation.MessageService.MessagePage;
import com.brewflock.platformservice.chat.internal.conversation.MessageService.DeliveredCursor;
import com.brewflock.platformservice.chat.internal.conversation.Typing;
import com.brewflock.platformservice.chat.internal.conversation.MessageService.ReadCursor;
import com.brewflock.platformservice.chat.internal.web.Payloads.Bootstrap;
import com.brewflock.platformservice.chat.internal.web.Payloads.Items;
import com.brewflock.platformservice.chat.internal.web.Payloads.NewConversation;
import com.brewflock.platformservice.chat.internal.web.Payloads.NewMessage;
import com.brewflock.platformservice.chat.internal.web.Payloads.NewDeliveredCursor;
import com.brewflock.platformservice.chat.internal.web.Payloads.TypingSignal;
import com.brewflock.platformservice.chat.internal.web.Payloads.NewReadCursor;
import com.brewflock.platformservice.chat.internal.widget.WidgetConfigService;
import com.brewflock.platformservice.chat.internal.widget.WidgetSessionService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpHeaders;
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

/**
 * For customers of a website. Both headers are optional to the framework so that a missing one is refused as
 * the contract says, not as a malformed request.
 */
@RestController
@RequestMapping("/api/v1/chat/widget")
class WidgetController {

    private static final String SESSION = "X-Chat-Session";
    private static final String ORIGIN = "Origin";

    private final WidgetSessionService sessions;
    private final ConversationService conversations;
    private final MessageService messages;
    private final CloseAndTransfer lifecycle;
    private final Typing typing;
    private final WidgetConfigService configs;

    WidgetController(WidgetSessionService sessions, ConversationService conversations, MessageService messages,
                     CloseAndTransfer lifecycle, Typing typing, WidgetConfigService configs) {
        this.configs = configs;
        this.typing = typing;
        this.sessions = sessions;
        this.conversations = conversations;
        this.messages = messages;
        this.lifecycle = lifecycle;
    }

    // No Origin check: not secret, browsers leave Origin off some GETs, and checking it would split the cache.
    // Setting Cache-Control here keeps Spring Security from writing its no-cache headers
    @Operation(summary = "A widget site's look and feel, by its key; public and cacheable")
    @GetMapping("/config")
    ResponseEntity<WidgetConfigService.WidgetConfig> config(@RequestParam(required = false) String key) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "public, max-age=60")
                .body(configs.published(key));
    }

    @Operation(summary = "Start or renew a customer session; a Keycloak token is optional")
    @PostMapping("/bootstrap")
    @ResponseStatus(HttpStatus.CREATED)
    WidgetSessionService.Session bootstrap(@AuthenticationPrincipal Jwt token,
                                           @RequestHeader(name = ORIGIN, required = false) String origin,
                                           @RequestHeader(name = SESSION, required = false) String session,
                                           @Valid @RequestBody Bootstrap request) {
        return sessions.bootstrap(request.widgetKey(), request.displayName(), session, origin, token);
    }

    @PostMapping("/session/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@RequestHeader(name = ORIGIN, required = false) String origin,
                @RequestHeader(name = SESSION, required = false) String session) {
        sessions.revoke(session, origin);
    }

    @PostMapping("/conversations")
    ResponseEntity<Conversation> create(@RequestHeader(name = ORIGIN, required = false) String origin,
                                        @RequestHeader(name = SESSION, required = false) String session,
                                        @Valid @RequestBody NewConversation request) {
        var result = conversations.create(session, origin, request.clientMessageId(), request.body(),
                request.subject());
        return Payloads.createdOrReplayed(result.value(), result.created());
    }

    @GetMapping("/conversations")
    Items<Conversation> list(@RequestHeader(name = ORIGIN, required = false) String origin,
                             @RequestHeader(name = SESSION, required = false) String session,
                             @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
                             @RequestParam(required = false) UUID beforeId) {
        return new Items<>(conversations.list(session, origin, limit, beforeId));
    }

    @GetMapping("/conversations/{conversationId}")
    Conversation get(@RequestHeader(name = ORIGIN, required = false) String origin,
                     @RequestHeader(name = SESSION, required = false) String session,
                     @PathVariable UUID conversationId) {
        return conversations.get(session, origin, conversationId);
    }

    @GetMapping("/conversations/{conversationId}/messages")
    MessagePage history(@RequestHeader(name = ORIGIN, required = false) String origin,
                        @RequestHeader(name = SESSION, required = false) String session,
                        @PathVariable UUID conversationId,
                        @RequestParam(required = false) @Min(0) Long beforeSeq,
                        @RequestParam(required = false) @Min(0) Long afterSeq,
                        @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        Payloads.oneDirection(beforeSeq, afterSeq);
        return messages.history(session, origin, conversationId, beforeSeq, afterSeq, limit);
    }

    @PostMapping("/conversations/{conversationId}/messages")
    ResponseEntity<Message> send(@RequestHeader(name = ORIGIN, required = false) String origin,
                                 @RequestHeader(name = SESSION, required = false) String session,
                                 @PathVariable UUID conversationId, @Valid @RequestBody NewMessage request) {
        var result = messages.send(session, origin, conversationId, request.clientMessageId(), request.body());
        return Payloads.createdOrReplayed(result.value(), result.created());
    }

    @PutMapping("/conversations/{conversationId}/read-cursor")
    ReadCursor read(@RequestHeader(name = ORIGIN, required = false) String origin,
                    @RequestHeader(name = SESSION, required = false) String session,
                    @PathVariable UUID conversationId, @Valid @RequestBody NewReadCursor request) {
        return messages.read(session, origin, conversationId, request.lastReadSeq());
    }

    @PutMapping("/conversations/{conversationId}/delivered-cursor")
    DeliveredCursor delivered(@RequestHeader(name = ORIGIN, required = false) String origin,
                              @RequestHeader(name = SESSION, required = false) String session,
                              @PathVariable UUID conversationId, @Valid @RequestBody NewDeliveredCursor request) {
        return messages.delivered(session, origin, conversationId, request.lastDeliveredSeq());
    }

    @Operation(summary = "Tell the assigned agent the customer is (not) typing; nothing is stored")
    @PostMapping("/conversations/{conversationId}/typing")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void typing(@RequestHeader(name = ORIGIN, required = false) String origin,
                @RequestHeader(name = SESSION, required = false) String session,
                @PathVariable UUID conversationId, @Valid @RequestBody TypingSignal request) {
        typing.fromCustomer(session, origin, conversationId, request.typing());
    }

    @PostMapping("/conversations/{conversationId}/close")
    Conversation close(@RequestHeader(name = ORIGIN, required = false) String origin,
                       @RequestHeader(name = SESSION, required = false) String session,
                       @PathVariable UUID conversationId) {
        return lifecycle.closeAsCustomer(session, origin, conversationId);
    }
}
