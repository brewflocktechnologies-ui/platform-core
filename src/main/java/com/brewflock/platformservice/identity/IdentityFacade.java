package com.brewflock.platformservice.identity;

import org.springframework.security.oauth2.jwt.Jwt;

/** The identity module's API. */
public interface IdentityFacade {

    /**
     * The platform user behind a validated access token, created on first sight of its issuer and subject.
     * Never creates a tenant membership. Refuses a user that is not active.
     */
    IdentityPrincipal resolve(Jwt token);
}
