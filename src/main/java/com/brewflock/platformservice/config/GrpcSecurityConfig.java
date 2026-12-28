package com.brewflock.platformservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.grpc.server.security.AuthenticationProcessInterceptor;
import org.springframework.grpc.server.security.GrpcSecurity;
import org.springframework.security.config.Customizer;

/**
 * The gRPC twin of {@link SecurityConfig}: the same access tokens and the same platform-administrator rule. An
 * RPC that is not listed here is refused, so a new one is opened on purpose. Tenant membership and permission
 * are checked by the use cases, as for REST.
 */
@Configuration
class GrpcSecurityConfig {

    @Bean
    @GlobalServerInterceptor
    AuthenticationProcessInterceptor grpcAuthentication(GrpcSecurity grpc) throws Exception {
        return grpc
                .authorizeRequests(rules -> rules
                        .methods("grpc.health.v1.Health/Check", "grpc.health.v1.Health/Watch").permitAll()
                        // Only registered when GRPC_REFLECTION_ENABLED
                        .methods("grpc.reflection.v1.ServerReflection/ServerReflectionInfo",
                                "grpc.reflection.v1alpha.ServerReflection/ServerReflectionInfo").permitAll()
                        .methods("platform.tenancy.v1.TenantRegistryService/ListTenants",
                                "platform.tenancy.v1.TenantRegistryService/CreateTenant",
                                "platform.tenancy.v1.TenantRegistryService/GetTenant",
                                "platform.tenancy.v1.TenantRegistryService/RenameTenant",
                                "platform.tenancy.v1.TenantRegistryService/SuspendTenant",
                                "platform.tenancy.v1.TenantRegistryService/ActivateTenant",
                                "platform.tenancy.v1.TenantRegistryService/ListTenantMemberships",
                                "platform.tenancy.v1.TenantRegistryService/ListAuditEvents",
                                "platform.entitlement.v1.SubscriptionService/GetSubscription",
                                "platform.entitlement.v1.SubscriptionService/SetSubscription",
                                "platform.identity.v1.IdentityService/SearchUsers")
                        .hasAuthority("ROLE_" + PlatformRoles.ADMIN)
                        .methods("platform.identity.v1.IdentityService/GetMe",
                                "platform.tenancy.v1.TenancyService/ListMyTenants",
                                "platform.tenancy.v1.CurrentTenantService/GetCurrentTenant",
                                "platform.tenancy.v1.CurrentTenantService/RenameCurrentTenant",
                                "platform.tenancy.v1.CurrentTenantService/ListMemberships",
                                "platform.tenancy.v1.CurrentTenantService/LookupUser",
                                "platform.tenancy.v1.CurrentTenantService/AddMembership",
                                "platform.tenancy.v1.CurrentTenantService/ChangeMembershipRole",
                                "platform.tenancy.v1.CurrentTenantService/RevokeMembership",
                                "platform.organization.v1.OrganizationService/ListOrganizations",
                                "platform.organization.v1.OrganizationService/GetOrganization",
                                "platform.organization.v1.OrganizationService/CreateOrganization",
                                "platform.organization.v1.OrganizationService/RenameOrganization",
                                "platform.organization.v1.OrganizationService/SuspendOrganization",
                                "platform.organization.v1.OrganizationService/ActivateOrganization",
                                "platform.organization.v1.OrganizationService/ArchiveOrganization",
                                "platform.organization.v1.OrganizationService/ListOrganizationMemberships",
                                "platform.organization.v1.OrganizationService/AddOrganizationMembership",
                                "platform.organization.v1.OrganizationService/ChangeOrganizationMembershipRole",
                                "platform.organization.v1.OrganizationService/RevokeOrganizationMembership",
                                "platform.organization.v1.OrganizationService/ListWorkspaces",
                                "platform.organization.v1.OrganizationService/CreateWorkspace",
                                "platform.organization.v1.WorkspaceService/ListMyWorkspaces",
                                "platform.organization.v1.WorkspaceService/GetWorkspace",
                                "platform.organization.v1.WorkspaceService/EnterWorkspace",
                                "platform.organization.v1.WorkspaceService/RenameWorkspace",
                                "platform.organization.v1.WorkspaceService/SuspendWorkspace",
                                "platform.organization.v1.WorkspaceService/ActivateWorkspace",
                                "platform.organization.v1.WorkspaceService/ArchiveWorkspace",
                                "platform.organization.v1.WorkspaceService/ListWorkspaceMemberships",
                                "platform.organization.v1.WorkspaceService/AddWorkspaceMembership",
                                "platform.organization.v1.WorkspaceService/ChangeWorkspaceMembershipRole",
                                "platform.organization.v1.WorkspaceService/RevokeWorkspaceMembership",
                                "platform.chat.v1.ChatSetupService/CreateInbox",
                                "platform.chat.v1.ChatSetupService/UpdateInbox",
                                "platform.chat.v1.ChatSetupService/ListInboxes",
                                "platform.chat.v1.ChatSetupService/CreateWidgetSite",
                                "platform.chat.v1.ChatSetupService/ListWidgetSites",
                                "platform.chat.v1.ChatSetupService/UpdateWidgetSite",
                                "platform.chat.v1.ChatAgentService/GetMyAgent",
                                "platform.chat.v1.ChatAgentService/SetMyStatus",
                                "platform.chat.v1.ChatAgentService/Heartbeat",
                                "platform.chat.v1.ChatAgentService/Disconnect",
                                "platform.chat.v1.ChatAgentService/ListMyOffers",
                                "platform.chat.v1.ChatAgentService/ListMyConversations",
                                "platform.chat.v1.ChatAgentService/EnrolAgent",
                                "platform.chat.v1.ChatAgentService/ListAgents",
                                "platform.chat.v1.ChatAgentService/SetInboxAgent",
                                "platform.chat.v1.ChatAssignmentService/ListQueue",
                                "platform.chat.v1.ChatAssignmentService/ClaimQueueEntry",
                                "platform.chat.v1.ChatAssignmentService/AcceptAssignment",
                                "platform.chat.v1.ChatAssignmentService/DeclineAssignment",
                                "platform.chat.v1.ChatConversationService/ListConversations",
                                "platform.chat.v1.ChatConversationService/GetConversation",
                                "platform.chat.v1.ChatConversationService/ListMessages",
                                "platform.chat.v1.ChatConversationService/SendMessage",
                                "platform.chat.v1.ChatConversationService/SetReadCursor",
                                "platform.chat.v1.ChatConversationService/SetDeliveredCursor",
                                "platform.chat.v1.ChatConversationService/SetTyping",
                                "platform.chat.v1.ChatConversationService/CloseConversation",
                                "platform.chat.v1.ChatConversationService/TransferConversation",
                                "platform.chat.v1.ChatRealtimeService/CreateRealtimeToken",
                                "platform.feature.v1.FeatureService/GetMyCapabilities",
                                "platform.feature.v1.FeatureService/GetSupportSettings",
                                "platform.feature.v1.FeatureService/SetSupportSettings")
                        .authenticated()
                        .allRequests().denyAll())
                .oauth2ResourceServer(server -> server
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(PlatformRoles.converter())))
                .build();
    }
}
