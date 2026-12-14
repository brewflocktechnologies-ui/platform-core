package com.brewflock.platformservice.identity.internal;

import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.identity.IdentityPrincipal;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;

@Service
class IdentityResolutionService implements IdentityFacade {

    private static final String ACTOR = "identity-provisioning";

    private final ExternalIdentityRepository identities;
    private final PlatformUserRepository users;
    private final TransactionTemplate transaction;

    IdentityResolutionService(ExternalIdentityRepository identities, PlatformUserRepository users,
                              PlatformTransactionManager transactions) {
        this.identities = identities;
        this.users = users;
        // Its own transaction even if a caller has one: a lost race must not abort the caller's
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public IdentityPrincipal resolve(Jwt token) {
        String issuer = token.getClaimAsString("iss");
        String subject = token.getSubject();
        if (issuer == null || subject == null || subject.isBlank()) {
            throw new InvalidBearerTokenException("The token names no subject");
        }
        PlatformUser user = find(issuer, subject).orElseGet(() -> provision(token, issuer, subject));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new AccessDeniedException("The account is not active");
        }
        return new IdentityPrincipal(user.getId(), user.getDisplayName(), user.getEmail(), user.getStatus().name());
    }

    private Optional<PlatformUser> find(String issuer, String subject) {
        return identities.findByIssuerAndSubject(issuer, subject)
                .flatMap(identity -> users.findById(identity.getUserId()));
    }

    /**
     * User and identity in one transaction. Two first requests can race, here or on another instance: the
     * unique (issuer, subject) lets one commit, the other rolls back whole and reads the winner's user.
     */
    private PlatformUser provision(Jwt token, String issuer, String subject) {
        try {
            return transaction.execute(status -> {
                PlatformUser user = users.save(new PlatformUser(displayName(token), verifiedEmail(token), ACTOR));
                identities.saveAndFlush(new ExternalIdentity(user.getId(), issuer, subject, ACTOR));
                return user;
            });
        } catch (DataIntegrityViolationException raced) {
            return find(issuer, subject).orElseThrow(() -> raced);
        }
    }

    private static String displayName(Jwt token) {
        String name = token.getClaimAsString("name");
        return name != null ? name : token.getClaimAsString("preferred_username");
    }

    private static String verifiedEmail(Jwt token) {
        return Boolean.TRUE.equals(token.getClaimAsBoolean("email_verified")) ? token.getClaimAsString("email") : null;
    }
}
