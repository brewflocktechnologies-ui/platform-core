package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OnlineStatusTrackerTest {

    private static final Long INBOX = 5L;
    private static final Long OTHER_INBOX = 6L;
    private static final long EXPIRED_BY_SECONDS = 60;

    private final OnlineStatusTracker tracker = new OnlineStatusTracker();

    @SuppressWarnings("unchecked")
    private Map<String, Long> presence() {
        return (Map<String, Long>) ReflectionTestUtils.getField(tracker, "agentPresence");
    }

    /** Pretends the last heartbeat of this agent happened a minute ago, outside the 20 second window. */
    private void expireHeartbeat(long agentId, long inboxId) {
        presence().put("inbox:" + inboxId + ":agent:" + agentId,
                Instant.now().getEpochSecond() - EXPIRED_BY_SECONDS);
    }

    @Test
    void agentWithoutHeartbeatIsOffline() {
        assertThat(tracker.isAgentOnline(1L, INBOX)).isFalse();
    }

    @Test
    void agentIsOnlineRightAfterHeartbeat() {
        tracker.recordHeartbeat(1L, INBOX);

        assertThat(tracker.isAgentOnline(1L, INBOX)).isTrue();
    }

    @Test
    void agentIsOfflineWhenHeartbeatIsOutsideTheWindow() {
        tracker.recordHeartbeat(1L, INBOX);
        expireHeartbeat(1L, INBOX);

        assertThat(tracker.isAgentOnline(1L, INBOX)).isFalse();
    }

    @Test
    void getOnlineAgentsReturnsOnlyRecentAgentsOfThatInbox() {
        tracker.recordHeartbeat(1L, INBOX);
        tracker.recordHeartbeat(2L, INBOX);
        tracker.recordHeartbeat(3L, OTHER_INBOX);
        expireHeartbeat(2L, INBOX);

        assertThat(tracker.getOnlineAgents(INBOX)).containsExactly(1L);
    }

    @Test
    void removeAgentTakesItOffline() {
        tracker.recordHeartbeat(1L, INBOX);

        tracker.removeAgent(1L, INBOX);

        assertThat(tracker.isAgentOnline(1L, INBOX)).isFalse();
    }

    @Test
    void clearInboxAgentsOnlyAffectsThatInbox() {
        tracker.recordHeartbeat(1L, INBOX);
        tracker.recordHeartbeat(2L, OTHER_INBOX);

        tracker.clearInboxAgents(INBOX);

        assertThat(tracker.isAgentOnline(1L, INBOX)).isFalse();
        assertThat(tracker.isAgentOnline(2L, OTHER_INBOX)).isTrue();
    }
}