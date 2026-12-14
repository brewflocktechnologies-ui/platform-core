package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.platformservice.chat.internal.realtime.RealtimeTokens;
import com.brewflock.platformservice.chat.internal.realtime.RealtimeTokens.RealtimeToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Tokens for the live connection, for customers and agents. */
@RestController
@RequestMapping("/api/v1/chat")
class RealtimeController {

    private final RealtimeTokens tokens;

    RealtimeController(RealtimeTokens tokens) {
        this.tokens = tokens;
    }

    @Operation(summary = "A 5 minute connection token for the customer's channel")
    @PostMapping("/widget/realtime/token")
    RealtimeToken customer(@RequestHeader(name = "Origin", required = false) String origin,
                           @RequestHeader(name = "X-Chat-Session", required = false) String session) {
        return tokens.customer(session, origin);
    }

    @Operation(summary = "A 5 minute connection token for the agent's own channel and inbox channels")
    @SecurityRequirement(name = "bearer")
    @PostMapping("/agents/me/realtime/token")
    RealtimeToken agent(@AuthenticationPrincipal Jwt token, @RequestHeader("X-Tenant-ID") UUID tenantId) {
        return tokens.agent(token, tenantId);
    }
}
