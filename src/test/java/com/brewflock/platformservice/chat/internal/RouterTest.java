package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AgentAssignmentService;
import com.brewflock.platformservice.tenant.TenantSession;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RouterTest {
    private final ChatStore store = mock(ChatStore.class);
    private final AgentAssignmentService assignments = mock(AgentAssignmentService.class);
    private final Router router = new Router(store, mock(TenantSession.class), assignments,
            mock(PlatformTransactionManager.class));

    @Test
    void aFailingTenantDoesNotStopTheSweep() {
        UUID broken = UUID.randomUUID();
        UUID healthy = UUID.randomUUID();
        when(store.activeTenants()).thenReturn(List.of(broken, healthy));
        when(store.findRoutable(broken, 100)).thenThrow(new IllegalStateException("no database"));

        router.sweep();

        verify(store).findRoutable(healthy, 100);
    }

    @Test
    void aFailingOrBusyConversationDoesNotStopTheOthers() {
        UUID tenant = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        UUID busy = UUID.randomUUID();
        UUID waiting = UUID.randomUUID();
        when(store.findRoutable(tenant, 100)).thenReturn(List.of(broken, busy, waiting));
        when(store.tryLockConversation(tenant, broken)).thenThrow(new IllegalStateException("lock"));
        when(store.tryLockConversation(tenant, busy)).thenReturn(false);
        when(store.tryLockConversation(tenant, waiting)).thenReturn(true);
        when(assignments.autoAssign(tenant, waiting)).thenReturn(Optional.empty());

        assertThat(router.route(tenant)).isZero();
        verify(assignments).autoAssign(tenant, waiting);
    }
}
