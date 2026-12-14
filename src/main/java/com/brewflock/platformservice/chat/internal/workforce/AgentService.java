package com.brewflock.platformservice.chat.internal.workforce;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.events.Outbox;
import com.brewflock.platformservice.chat.internal.realtime.Centrifugo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Who the agents are, which inboxes they serve, and whether they are there. */
@Service
public class AgentService {

    public record Agent(UUID userId, String status, int maxConcurrent, int activeCount, int reservedCount,
                        boolean connected, List<UUID> inboxIds) {
    }

    public record Lease(UUID clientSessionId, Instant leaseExpiresAt) {
    }

    // With a workspace, only its inboxes are told: others are none of its administrators' business
    private static final String SELECT = """
            SELECT a.user_id, a.workforce_status, a.max_concurrent, a.active_count, a.reserved_count,
                EXISTS (SELECT 1 FROM platform.chat_agent_session s WHERE s.tenant_id = a.tenant_id
                    AND s.user_id = a.user_id AND s.status = 'CONNECTED'
                    AND s.lease_expires_at > clock_timestamp()) connected,
                (SELECT coalesce(string_agg(i.inbox_id::text, ' ' ORDER BY i.inbox_id), '')
                    FROM platform.chat_agent_inbox i WHERE i.tenant_id = a.tenant_id AND i.user_id = a.user_id
                    AND i.enabled AND (CAST(:workspace AS uuid) IS NULL OR i.workspace_id = :workspace)) inboxes
            FROM platform.chat_agent a WHERE a.tenant_id = :tenant
            """;

    private final ChatScope scope;
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final Centrifugo centrifugo;
    private final Duration lease;

    AgentService(ChatScope scope, Outbox outbox, JdbcClient jdbc, Centrifugo centrifugo,
                 @Value("${app.chat.presence-lease:45s}") Duration lease) {
        this.scope = scope;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.centrifugo = centrifugo;
        this.lease = lease;
    }

    /** Makes a member of the workspace an agent, or changes their capacity. Below what they hold is allowed. */
    public Agent enrol(Jwt token, UUID tenantId, UUID workspaceId, UUID userId, int maxConcurrent) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_CONFIGURE), staff -> {
            requireHandler(tenantId, userId, workspaceId);
            jdbc.sql("INSERT INTO platform.chat_agent (tenant_id, user_id, max_concurrent, created_by, updated_by) "
                            + "VALUES (:tenant, :user, :max, :by, :by) ON CONFLICT (tenant_id, user_id) DO UPDATE "
                            + "SET max_concurrent = excluded.max_concurrent, updated_by = excluded.updated_by, "
                            + "version = chat_agent.version + 1")
                    .param("tenant", tenantId).param("user", userId).param("max", maxConcurrent)
                    .param("by", staff.userId().toString()).update();
            return require(tenantId, workspaceId, userId);
        });
    }

    public Agent setInbox(Jwt token, UUID tenantId, UUID workspaceId, UUID inboxId, UUID userId, boolean enabled) {
        Agent agent = scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_CONFIGURE), staff -> {
            jdbc.sql("SELECT id FROM platform.chat_inbox WHERE tenant_id = :tenant AND workspace_id = :workspace "
                            + "AND id = :id")
                    .param("tenant", tenantId).param("workspace", workspaceId).param("id", inboxId)
                    .query(UUID.class).optional().orElseThrow(ChatError.NOT_FOUND::refuse);
            enrolled(tenantId, userId).orElseThrow(ChatError.AGENT_INVALID::refuse);
            if (enabled) {
                requireHandler(tenantId, userId, workspaceId);
                jdbc.sql("INSERT INTO platform.chat_agent_inbox "
                                + "(tenant_id, workspace_id, inbox_id, user_id, created_by, updated_by) "
                                + "VALUES (:tenant, :workspace, :inbox, :user, :by, :by) "
                                + "ON CONFLICT (tenant_id, inbox_id, user_id) DO UPDATE "
                                + "SET enabled = true, updated_by = excluded.updated_by")
                        .param("tenant", tenantId).param("workspace", workspaceId).param("inbox", inboxId)
                        .param("user", userId).param("by", staff.userId().toString()).update();
            } else {
                // Taking someone out never depends on their membership still being there
                int left = jdbc.sql("UPDATE platform.chat_agent_inbox SET enabled = false, updated_by = :by "
                                + "WHERE tenant_id = :tenant AND inbox_id = :inbox AND user_id = :user")
                        .param("by", staff.userId().toString()).param("tenant", tenantId).param("inbox", inboxId)
                        .param("user", userId).update();
                // Never in this inbox: nothing about them is told and nothing is done to them
                if (left == 0) {
                    throw ChatError.NOT_FOUND.refuse();
                }
            }
            return require(tenantId, workspaceId, userId);
        });
        if (!enabled) {
            // Committed by now. Their next token leaves the inbox out
            centrifugo.disconnect("user:" + userId);
        }
        return agent;
    }

    /** The agents of the workspace's inboxes and members. */
    public List<Agent> list(Jwt token, UUID tenantId, UUID workspaceId) {
        var readers = Set.of(Permissions.CHAT_CONFIGURE, Permissions.CHAT_SUPERVISE);
        return scope.staff(token, tenantId, workspaceId, readers, staff -> find(tenantId, workspaceId, null));
    }

    public Agent me(Jwt token, UUID tenantId) {
        return scope.agent(token, tenantId, userId -> own(tenantId, userId));
    }

    public Agent setStatus(Jwt token, UUID tenantId, String status) {
        return scope.agent(token, tenantId, userId -> {
            jdbc.sql("UPDATE platform.chat_agent SET workforce_status = :status, version = version + 1 "
                            + "WHERE tenant_id = :tenant AND user_id = :user")
                    .param("status", status).param("tenant", tenantId).param("user", userId).update();
            Agent agent = own(tenantId, userId);
            outbox.due(tenantId, "DISPATCH");
            return agent;
        });
    }

    /** One lease per browser tab; the agent is there while any of them runs. */
    public Lease heartbeat(Jwt token, UUID tenantId, UUID clientSessionId) {
        return scope.agent(token, tenantId, userId -> {
            enrolled(tenantId, userId).orElseThrow(ChatError.NOT_FOUND::refuse);
            Instant expiresAt = jdbc.sql("INSERT INTO platform.chat_agent_session AS s "
                            + "(tenant_id, user_id, client_session_id, lease_expires_at) VALUES (:tenant, :user, "
                            + ":session, clock_timestamp() + make_interval(secs => :lease)) "
                            + "ON CONFLICT (tenant_id, user_id, client_session_id) DO UPDATE SET "
                            + "status = 'CONNECTED', last_heartbeat_at = now(), "
                            + "lease_expires_at = excluded.lease_expires_at RETURNING s.lease_expires_at")
                    .param("tenant", tenantId).param("user", userId).param("session", clientSessionId)
                    .param("lease", lease.toMillis() / 1000.0)
                    .query((rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
            // They may be able to take what nobody could
            outbox.due(tenantId, "DISPATCH", "PRESENCE");
            return new Lease(clientSessionId, expiresAt);
        });
    }

    public void disconnect(Jwt token, UUID tenantId, UUID clientSessionId) {
        scope.agent(token, tenantId, userId -> {
            enrolled(tenantId, userId).orElseThrow(ChatError.NOT_FOUND::refuse);
            return jdbc.sql("UPDATE platform.chat_agent_session SET status = 'DISCONNECTED' "
                            + "WHERE tenant_id = :tenant AND user_id = :user AND client_session_id = :session")
                    .param("tenant", tenantId).param("user", userId).param("session", clientSessionId).update();
        });
    }

    private void requireHandler(UUID tenantId, UUID userId, UUID workspaceId) {
        if (!scope.handles(tenantId, userId, workspaceId)) {
            throw ChatError.AGENT_INVALID.refuse();
        }
    }

    private java.util.Optional<UUID> enrolled(UUID tenantId, UUID userId) {
        return jdbc.sql("SELECT user_id FROM platform.chat_agent WHERE tenant_id = :tenant AND user_id = :user")
                .param("tenant", tenantId).param("user", userId).query(UUID.class).optional();
    }

    private Agent own(UUID tenantId, UUID userId) {
        return require(tenantId, null, userId);
    }

    private Agent require(UUID tenantId, UUID workspaceId, UUID userId) {
        return find(tenantId, workspaceId, userId).stream().findFirst().orElseThrow(ChatError.NOT_FOUND::refuse);
    }

    // One agent, or with a null user all of the workspace's
    private List<Agent> find(UUID tenantId, UUID workspaceId, UUID userId) {
        String who = userId != null ? "AND a.user_id = :user" : """
                AND (EXISTS (SELECT 1 FROM platform.chat_agent_inbox i WHERE i.tenant_id = a.tenant_id
                        AND i.user_id = a.user_id AND i.workspace_id = :workspace AND i.enabled)
                    OR EXISTS (SELECT 1 FROM platform.workspace_membership m WHERE m.tenant_id = a.tenant_id
                        AND m.user_id = a.user_id AND m.workspace_id = :workspace AND m.status = 'ACTIVE'))
                ORDER BY a.user_id
                """;
        var query = jdbc.sql(SELECT + who).param("tenant", tenantId).param("workspace", workspaceId);
        if (userId != null) {
            query = query.param("user", userId);
        }
        return query.query((rs, i) -> new Agent(rs.getObject("user_id", UUID.class),
                        rs.getString("workforce_status"), rs.getInt("max_concurrent"), rs.getInt("active_count"),
                        rs.getInt("reserved_count"), rs.getBoolean("connected"),
                        Arrays.stream(rs.getString("inboxes").split(" ")).filter(id -> !id.isEmpty())
                                .map(UUID::fromString).toList()))
                .list();
    }
}
