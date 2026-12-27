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
                        .methods("platform.tenancy.v1.TenantRegistryService/ListTenants")
                        .hasAuthority("ROLE_" + PlatformRoles.ADMIN)
                        .methods("platform.identity.v1.IdentityService/GetMe",
                                "platform.tenancy.v1.TenancyService/ListMyTenants",
                                "platform.organization.v1.OrganizationService/ListOrganizations",
                                "platform.organization.v1.OrganizationService/GetOrganization",
                                "platform.organization.v1.OrganizationService/CreateOrganization")
                        .authenticated()
                        .allRequests().denyAll())
                .oauth2ResourceServer(server -> server
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(PlatformRoles.converter())))
                .build();
    }
}
