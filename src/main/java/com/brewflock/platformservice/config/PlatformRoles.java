package com.brewflock.platformservice.config;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * The one thing read from a token besides who it is: Keycloak's realm role for platform administrators.
 * Everything about tenants comes from the database.
 */
final class PlatformRoles {

    static final String ADMIN = "PLATFORM_ADMIN";
    private static final String KEYCLOAK_ROLE = "platform-admin";

    static JwtAuthenticationConverter converter() {
        Converter<Jwt, Collection<GrantedAuthority>> authorities = token -> {
            Map<String, Object> realm = token.getClaimAsMap("realm_access");
            boolean admin = realm != null && realm.get("roles") instanceof Collection<?> roles
                    && roles.contains(KEYCLOAK_ROLE);
            return admin ? List.of(new SimpleGrantedAuthority("ROLE_" + ADMIN)) : List.of();
        };
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    private PlatformRoles() {
    }
}
