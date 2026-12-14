package com.brewflock.platformservice.identity;

import com.brewflock.platformservice.PlatformDatabase;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GET /api/v1/me over real HTTP, on platform-db's schema as the least-privilege role. Tokens are signed
 * with a test key whose public half is served as the JWK set, standing in for Keycloak.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdentityIT {

    private static final String ISSUER = "http://issuer.test/realms/platform";
    private static final String AUDIENCE = "platform-core";
    private static final RSAKey KEY = key("test-key");
    private static final HttpServer JWKS = jwks();

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        PlatformDatabase database = PlatformDatabase.start();
        registry.add("spring.datasource.url", database.container()::getJdbcUrl);
        registry.add("spring.datasource.username", () -> PlatformDatabase.APP_ROLE);
        registry.add("spring.datasource.password", () -> PlatformDatabase.APP_PASSWORD);
        registry.add("app.security.admin.password", () -> "it-admin-password");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/certs");
        registry.add("spring.security.oauth2.resourceserver.jwt.audiences", () -> AUDIENCE);
    }

    @AfterAll
    static void stopKeys() {
        JWKS.stop(0);
    }

    @Test
    void theFirstCallProvisionsAndLaterCallsFindTheSameUser() throws Exception {
        String subject = UUID.randomUUID().toString();
        String token = token(subject, claims -> { });

        HttpResponse<String> first = me(token);
        HttpResponse<String> second = me(token);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(first.body()).contains("\"displayName\":\"Test Person\"", "\"email\":\"person@example.test\"",
                "\"status\":\"ACTIVE\"").doesNotContain(subject, ISSUER);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(identities(subject)).isEqualTo(1);
    }

    @Test
    void concurrentFirstCallsCreateOneUserAndLeaveNoOrphan() {
        String subject = UUID.randomUUID().toString();
        String email = subject + "@example.test";
        String token = token(subject, claims -> claims.claim("email", email));

        List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            calls.add(http.sendAsync(request(token), HttpResponse.BodyHandlers.ofString()));
        }
        List<HttpResponse<String>> responses = calls.stream().map(CompletableFuture::join).toList();

        assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(200);
        assertThat(responses.stream().map(HttpResponse::body).distinct()).hasSize(1);
        assertThat(identities(subject)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM platform.platform_user WHERE email = ?", email)).isEqualTo(1);
    }

    @Test
    void anUnverifiedEmailIsNotStored() throws Exception {
        String token = token(UUID.randomUUID().toString(), claims -> claims.claim("email_verified", false));

        assertThat(me(token).body()).contains("\"email\":null");
    }

    @Test
    void aSuspendedUserIsRefused() throws Exception {
        String subject = UUID.randomUUID().toString();
        String token = token(subject, claims -> { });
        assertThat(me(token).statusCode()).isEqualTo(200);
        PlatformDatabase.start().admin().update("UPDATE platform.platform_user SET status = 'SUSPENDED' "
                + "WHERE id = (SELECT user_id FROM platform.external_identity WHERE subject = ?)", subject);

        HttpResponse<String> response = me(token);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).isEqualTo("{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403,\"detail\":\"Access denied\"}");
    }

    @Test
    void invalidTokensAreRefusedAndProvisionNothing() throws Exception {
        String subject = UUID.randomUUID().toString();
        Instant past = Instant.now().minusSeconds(3600);

        assertRefused(null);
        assertRefused("not-a-token");
        assertRefused(token(subject, claims -> claims.expirationTime(Date.from(past))));
        assertRefused(token(subject, claims -> claims.issuer("http://issuer.test/realms/other")));
        assertRefused(token(subject, claims -> claims.audience("another-service")));
        // An ID token: same issuer, same audience, not for calling APIs
        assertRefused(token(subject, claims -> claims.claim("typ", "ID")));
        // Signed by someone else under the trusted key id
        assertRefused(sign(key("test-key"), base(subject).build()));
        // Not valid yet
        assertRefused(token(subject, claims -> claims.notBeforeTime(Date.from(Instant.now().plusSeconds(3600)))));
        // Unsigned, with everything else right
        assertRefused(new PlainJWT(base(subject).build()).serialize());

        assertThat(identities(subject)).isZero();
    }

    @Test
    void anotherAuthenticationSchemeIsNotAToken() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me"))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("admin:it-admin-password".getBytes()))
                .build();

        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
    }

    @Test
    void theApplicationRoleCannotDeleteIdentities() {
        var admin = PlatformDatabase.start().admin();

        assertThat(admin.queryForObject("SELECT has_table_privilege('platform_app', 'platform.external_identity', 'DELETE') "
                + "OR has_table_privilege('platform_app', 'platform.platform_user', 'DELETE')", Boolean.class)).isFalse();
    }

    private void assertRefused(String token) throws Exception {
        HttpResponse<String> response = me(token);

        assertThat(response.statusCode()).as(token).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(
                challenge -> assertThat(challenge).startsWith("Bearer"));
        assertThat(response.body()).isEqualTo("{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,\"detail\":\"A valid access token is required\"}");
    }

    private HttpRequest request(String token) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me"));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request.build();
    }

    private HttpResponse<String> me(String token) throws IOException, InterruptedException {
        return http.send(request(token), HttpResponse.BodyHandlers.ofString());
    }

    private static int identities(String subject) {
        return count("SELECT count(*) FROM platform.external_identity WHERE subject = ?", subject);
    }

    private static int count(String sql, String argument) {
        return PlatformDatabase.start().admin().queryForObject(sql, Integer.class, argument);
    }

    private static JWTClaimsSet.Builder base(String subject) {
        return new JWTClaimsSet.Builder().issuer(ISSUER).subject(subject).audience(AUDIENCE)
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("typ", "Bearer").claim("name", "Test Person")
                .claim("email", "person@example.test").claim("email_verified", true);
    }

    private static String token(String subject, Consumer<JWTClaimsSet.Builder> change) {
        JWTClaimsSet.Builder claims = base(subject);
        change.accept(claims);
        return sign(KEY, claims.build());
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey key(String id) {
        try {
            return new RSAKeyGenerator(2048).keyID(id).generate();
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
}
