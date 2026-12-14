package com.brewflock.platformservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;

@Configuration
public class AccessTokenConfig {

    /**
     * Added by Spring Boot to the signature, expiry, issuer and audience checks. Keycloak signs ID and
     * refresh tokens with the same issuer, and an ID token even has the same audience: only access tokens
     * (claim typ = Bearer) may call the API.
     */
    @Bean
    OAuth2TokenValidator<Jwt> accessTokensOnly() {
        return new JwtClaimValidator<String>("typ", "Bearer"::equalsIgnoreCase);
    }
}
