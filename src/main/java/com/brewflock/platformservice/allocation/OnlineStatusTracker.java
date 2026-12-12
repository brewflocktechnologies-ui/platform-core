package com.brewflock.platformservice.allocation;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory agent presence tracker (replaces Redis).
 * Tracks agent presence using a 20-second sliding window.
 * Agents must send heartbeats to stay marked as ONLINE.
 */
@Service
public class OnlineStatusTracker {
    private static final long PRESENCE_WINDOW_SECONDS = 20;
    private static final String INBOX_PREFIX = "inbox:";
    private static final String AGENT_SEGMENT = ":agent:";

    private final ConcurrentHashMap<String, Long> agentPresence = new ConcurrentHashMap<>();

    /**
     * Record agent heartbeat (agent is online)
     */
    public void recordHeartbeat(Long agentId, Long inboxId) {
        String key = getPresenceKey(inboxId, agentId);
        agentPresence.put(key, Instant.now().getEpochSecond());
    }

    /**
     * Check if agent is online (heartbeat exists and is recent)
     */
    public boolean isAgentOnline(Long agentId, Long inboxId) {
        String key = getPresenceKey(inboxId, agentId);
        Long lastHeartbeat = agentPresence.get(key);

        if (lastHeartbeat == null) {
            return false;
        }

        long elapsedSeconds = Instant.now().getEpochSecond() - lastHeartbeat;
        return elapsedSeconds < PRESENCE_WINDOW_SECONDS;
    }

    /**
     * Get all online agents for an inbox
     */
    public Set<Long> getOnlineAgents(Long inboxId) {
        String prefix = getInboxPrefix(inboxId);
        Set<Long> onlineAgents = new HashSet<>();
        long currentTime = Instant.now().getEpochSecond();

        agentPresence.forEach((key, lastHeartbeat) -> {
            if (key.startsWith(prefix)) {
                long elapsedSeconds = currentTime - lastHeartbeat;
                if (elapsedSeconds < PRESENCE_WINDOW_SECONDS) {
                    Long agentId = Long.parseLong(key.substring(prefix.length()));
                    onlineAgents.add(agentId);
                }
            }
        });

        return onlineAgents;
    }

    /**
     * Remove agent from online tracking (agent went offline)
     */
    public void removeAgent(Long agentId, Long inboxId) {
        String key = getPresenceKey(inboxId, agentId);
        agentPresence.remove(key);
    }

    /**
     * Clear all online agents for an inbox
     */
    public void clearInboxAgents(Long inboxId) {
        String prefix = getInboxPrefix(inboxId);
        agentPresence.keySet().removeIf(key -> key.startsWith(prefix));
    }

    private String getInboxPrefix(Long inboxId) {
        return INBOX_PREFIX + inboxId + AGENT_SEGMENT;
    }

    private String getPresenceKey(Long inboxId, Long agentId) {
        return getInboxPrefix(inboxId) + agentId;
    }
}