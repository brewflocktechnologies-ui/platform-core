package com.brewflock.platformservice;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.springframework.test.context.DynamicPropertyRegistry;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Stands in for Keycloak in integration tests: signs access tokens and serves the public key. Also points
 * the application at the throwaway database as the least-privilege role.
 */
public final class TestIssuer {

    private static final String ISSUER = "http://issuer.test/realms/platform";
    private static final RSAKey KEY = key();
    private static final HttpServer JWKS = jwks();

    public static void register(DynamicPropertyRegistry registry) {
        PlatformDatabase database = PlatformDatabase.start();
        registry.add("spring.datasource.url", database.container()::getJdbcUrl);
        registry.add("spring.datasource.username", () -> PlatformDatabase.APP_ROLE);
        registry.add("spring.datasource.password", () -> PlatformDatabase.APP_PASSWORD);
        registry.add("app.security.admin.password", () -> "it-admin-password");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/certs");
    }

    public static String token(String subject, String... realmRoles) {
        return token("Bearer", subject, realmRoles);
    }

    /** Signed like an access token, with another {@code typ}: an ID token is {@code ID}. */
    public static String token(String type, String subject, String[] realmRoles) {
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject(subject).audience("platform-core")
                .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                .claim("typ", type).claim("name", subject)
                .claim("realm_access", Map.of("roles", List.of(realmRoles)))
                .build();
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(KEY));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID("tenancy-test-key").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer jwks() {
        try {
            byte[] body = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/certs", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private TestIssuer() {
    }
}
