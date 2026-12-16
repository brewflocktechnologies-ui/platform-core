package com.brewflock.platformservice.chat.internal.realtime;

import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Connection tokens for Centrifugo. The channels are in the token, so the server subscribes the client and
 * the client asks for nothing.
 */
@Service
public class RealtimeTokens {

    public record RealtimeToken(String token, Instant expiresAt, List<String> channels, String endpoint) {
    }

    private record Inbox(UUID id, UUID workspaceId) {
    }

    private record Agent(UUID userId, List<String> channels) {
    }

    private static final Duration LIFETIME = Duration.ofMinutes(5);

    private final ChatScope scope;
    private final Centrifugo centrifugo;
    private final JdbcClient jdbc;

    RealtimeTokens(ChatScope scope, Centrifugo centrifugo, JdbcClient jdbc) {
        this.scope = scope;
        this.centrifugo = centrifugo;
        this.jdbc = jdbc;
    }

    public RealtimeToken customer(String sessionToken, String origin) {
        var visitor = scope.customer(sessionToken, origin, found -> found);
        return token("contact:" + visitor.contactId(),
                List.of(RealtimeRouting.contactChannel(visitor.tenantId(), visitor.contactId())));
    }

    /**
     * For an agent: their own channel and those of the enabled inboxes of workspaces they may still handle. For a
     * supervisor, enrolled or not: every inbox of the workspaces they supervise.
     */
    public RealtimeToken agent(Jwt jwt, UUID tenantId) {
        Agent agent = scope.agent(jwt, tenantId, userId -> {
            boolean enrolled = jdbc.sql("SELECT user_id FROM platform.chat_agent WHERE tenant_id = :tenant "
                            + "AND user_id = :user")
                    .param("tenant", tenantId).param("user", userId).query(UUID.class).optional().isPresent();
            var channels = new LinkedHashSet<String>();
            if (enrolled) {
                channels.add(RealtimeRouting.agentChannel(tenantId, userId));
                jdbc.sql("SELECT inbox_id, workspace_id FROM platform.chat_agent_inbox WHERE tenant_id = :tenant "
                                + "AND user_id = :user AND enabled ORDER BY inbox_id")
                        .param("tenant", tenantId).param("user", userId)
                        .query((rs, i) -> new Inbox(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
                        .list().stream()
                        .filter(inbox -> scope.handles(tenantId, userId, inbox.workspaceId()))
                        .forEach(inbox -> channels.add(RealtimeRouting.inboxChannel(tenantId, inbox.id())));
            }
            var supervised = new HashMap<UUID, Boolean>();
            jdbc.sql("SELECT id, workspace_id FROM platform.chat_inbox WHERE tenant_id = :tenant ORDER BY id")
                    .param("tenant", tenantId)
                    .query((rs, i) -> new Inbox(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
                    .list().stream()
                    .filter(inbox -> supervised.computeIfAbsent(inbox.workspaceId(),
                            workspace -> scope.supervises(tenantId, userId, workspace)))
                    .forEach(inbox -> channels.add(RealtimeRouting.inboxChannel(tenantId, inbox.id())));
            if (channels.isEmpty()) {
                throw ChatError.NOT_FOUND.refuse();
            }
            return new Agent(userId, List.copyOf(channels));
        });
        return token("user:" + agent.userId(), agent.channels());
    }

    // After the access checks, so that an unconfigured server tells a stranger nothing
    private RealtimeToken token(String subject, List<String> channels) {
        if (!centrifugo.configured()) {
            throw ChatError.REALTIME_UNAVAILABLE.refuse();
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder().subject(subject)
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plus(LIFETIME)))
                .claim("channels", channels).build());
        try {
            jwt.sign(new MACSigner(centrifugo.tokenSecret().getBytes(StandardCharsets.UTF_8)));
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot sign a realtime token", e);
        }
        return new RealtimeToken(jwt.serialize(), now.plus(LIFETIME), channels, centrifugo.publicUrl());
    }
}
