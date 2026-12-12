package com.brewflock.platformservice.allocation;

import com.brewflock.platformservice.tenant.HeaderTenantResolver;
import com.brewflock.platformservice.tenant.TenantNotAllowedException;
import com.brewflock.platformservice.tenant.TenantRequiredException;
import com.brewflock.platformservice.tenant.TenantResolver;
import com.brewflock.platformservice.tenant.TenantWebConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Controller through Spring MVC (no security, no database): parameter binding, tenant resolution, status mapping. */
@ExtendWith(MockitoExtension.class)
class AllocationControllerTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID INBOX = UUID.randomUUID();
    private static final UUID CONVERSATION = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();

    @Mock
    private AllocationService allocationService;
    @Mock
    private AgentAssignmentService agentAssignmentService;
    @Mock
    private TenantResolver tenantResolver;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        List<HandlerMethodArgumentResolver> resolvers = new ArrayList<>();
        new TenantWebConfig(tenantResolver).addArgumentResolvers(resolvers);
        mockMvc = MockMvcBuilders
                .standaloneSetup(new AllocationController(allocationService, agentAssignmentService))
                .setCustomArgumentResolvers(resolvers.toArray(HandlerMethodArgumentResolver[]::new))
                .build();
    }

    private void givenTenant() {
        when(tenantResolver.resolve(any())).thenReturn(TENANT);
    }

    @Test
    void assign_passesResolvedTenantAndIds() throws Exception {
        givenTenant();
        when(agentAssignmentService.assignConversation(TENANT, CONVERSATION, AGENT))
                .thenReturn(new AssignmentResult(CONVERSATION, AGENT, true, "Successfully assigned"));

        mockMvc.perform(post("/allocation/assign").header(HeaderTenantResolver.HEADER, "acme")
                        .param("conversationId", CONVERSATION.toString()).param("agentId", AGENT.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversation_id").value(CONVERSATION.toString()))
                .andExpect(jsonPath("$.agent_id").value(AGENT.toString()))
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void assign_rejected_is400WithErrorBody() throws Exception {
        givenTenant();
        when(agentAssignmentService.assignConversation(TENANT, CONVERSATION, AGENT))
                .thenThrow(new AllocationException("Agent is offline or has no free capacity"));

        mockMvc.perform(post("/allocation/assign")
                        .param("conversationId", CONVERSATION.toString()).param("agentId", AGENT.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Agent is offline or has no free capacity"));
    }

    @Test
    void assign_notFound_is404WithErrorBody() throws Exception {
        givenTenant();
        when(agentAssignmentService.assignConversation(TENANT, CONVERSATION, AGENT))
                .thenThrow(new ResourceNotFoundException("Conversation not found"));

        mockMvc.perform(post("/allocation/assign")
                        .param("conversationId", CONVERSATION.toString()).param("agentId", AGENT.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Conversation not found"));
    }

    @Test
    void missingTenant_is400AndServiceIsNotCalled() throws Exception {
        when(tenantResolver.resolve(any())).thenThrow(new TenantRequiredException("Missing X-Tenant-Key header"));

        mockMvc.perform(get("/allocation/queue").param("inboxId", INBOX.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Missing X-Tenant-Key header"));
        verifyNoInteractions(allocationService);
    }

    @Test
    void unknownTenant_is403AndServiceIsNotCalled() throws Exception {
        when(tenantResolver.resolve(any())).thenThrow(new TenantNotAllowedException("Unknown or inactive tenant"));

        mockMvc.perform(get("/allocation/available-agents").param("inboxId", INBOX.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Unknown or inactive tenant"));
        verifyNoInteractions(allocationService);
    }

    @Test
    void unassign_callsServiceWithReason() throws Exception {
        givenTenant();

        mockMvc.perform(post("/allocation/unassign").param("conversationId", CONVERSATION.toString())
                        .param("reason", "agent left"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(CONVERSATION.toString()))
                .andExpect(jsonPath("$.success").value(true));
        verify(agentAssignmentService).unassignConversation(TENANT, CONVERSATION, "agent left");
    }

    @Test
    void bulkAssign_defaultsTo50() throws Exception {
        givenTenant();
        when(allocationService.bulkAssignConversations(TENANT, INBOX, 50))
                .thenReturn(new BulkAssignmentResult(2, 3, "Assigned 2 of 3"));

        mockMvc.perform(post("/allocation/bulk-assign").param("inboxId", INBOX.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assigned_count").value(2))
                .andExpect(jsonPath("$.total_conversations").value(3));
    }

    @Test
    void availableAgents_returnsViews() throws Exception {
        givenTenant();
        when(allocationService.getAvailableAgents(TENANT, INBOX))
                .thenReturn(List.of(new AgentView(AGENT, UUID.randomUUID(), Availability.ONLINE, 1, 5)));

        mockMvc.perform(get("/allocation/available-agents").param("inboxId", INBOX.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inboxId").value(INBOX.toString()))
                .andExpect(jsonPath("$.agents[0].id").value(AGENT.toString()))
                .andExpect(jsonPath("$.agents[0].availability").value("ONLINE"))
                .andExpect(jsonPath("$.agents[0].activeCount").value(1));
    }

    @Test
    void updateStatus_bindsAvailabilityAndReturnsIt() throws Exception {
        givenTenant();

        mockMvc.perform(post("/allocation/update-status").param("agentId", AGENT.toString()).param("status", "AWAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.agentId").value(AGENT.toString()))
                .andExpect(jsonPath("$.status").value("AWAY"));
        verify(allocationService).updateAvailability(TENANT, AGENT, Availability.AWAY);
    }

    @Test
    void updateStatus_unknownAgent_is404() throws Exception {
        givenTenant();
        doThrow(new ResourceNotFoundException("Agent not found"))
                .when(allocationService).updateAvailability(TENANT, AGENT, Availability.OFFLINE);

        mockMvc.perform(post("/allocation/update-status").param("agentId", AGENT.toString()).param("status", "OFFLINE"))
                .andExpect(status().isNotFound());
    }

    @Test
    void queue_returnsSnakeCaseFields() throws Exception {
        givenTenant();
        when(allocationService.getQueueStatus(TENANT, INBOX))
                .thenReturn(new AllocationQueueStatus(INBOX, List.of(), List.of(), 7));

        mockMvc.perform(get("/allocation/queue").param("inboxId", INBOX.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inbox_id").value(INBOX.toString()))
                .andExpect(jsonPath("$.queue_length").value(7));
    }
}
