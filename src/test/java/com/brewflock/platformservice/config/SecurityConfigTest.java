package com.brewflock.platformservice.config;

import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringJUnitWebConfig(SecurityConfigTest.TestConfig.class)
class SecurityConfigTest {

    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_VALUE = "unit-test-value";
    private static final String HEALTH_PATH = "/actuator/health";
    private static final String OK = "ok";
    private static final String STAFF_ORIGIN = "http://staff.test";
    private static final String WEB_ORIGIN = "http://web.test";
    private static final String WIDGET_PATH = "/api/v1/chat/widget/ping";
    private static final String STAFF_PATH = "/api/v1/chat/ping";

    @Autowired
    private UserDetailsService userDetailsService;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void adminProperties(DynamicPropertyRegistry registry) {
        registry.add("app.security.admin.username", () -> ADMIN_USER);
        registry.add("app.security.admin.password", () -> ADMIN_VALUE);
        registry.add("app.metrics.port", () -> 9081);
        registry.add("app.chat.staff-origins", () -> STAFF_ORIGIN);
        registry.add("app.web.origins", () -> WEB_ORIGIN);
    }

    @BeforeEach
    void setUp(WebApplicationContext context) {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse();
    }

    @ParameterizedTest
    @CsvSource({"/actuator/health,200", "/actuator/metrics,401", "/anything-else,401"})
    void anonymousGetRequestsAreAuthorizedPerEndpoint(String path, int expectedStatus) throws Exception {
        assertThat(call(get(path)).getStatus()).isEqualTo(expectedStatus);
    }

    @Test
    void theApiRefusesACallWithoutATokenAndIgnoresTheAdminPassword() throws Exception {
        String basic = "Basic " + Base64.getEncoder()
                .encodeToString((ADMIN_USER + ":" + ADMIN_VALUE).getBytes(StandardCharsets.UTF_8));

        MockHttpServletResponse anonymous = call(get("/api/v1/me"));

        assertThat(anonymous.getStatus()).isEqualTo(401);
        assertThat(anonymous.getHeader("WWW-Authenticate")).startsWith("Bearer");
        assertThat(anonymous.getContentAsString()).isEqualTo("{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,\"detail\":\"A valid access token is required\"}");
        assertThat(call(get("/api/v1/me").header("Authorization", basic)).getStatus()).isEqualTo(401);
    }

    @Test
    void adminCanReachProtectedActuatorEndpoints() throws Exception {
        String credentials = ADMIN_USER + ":" + ADMIN_VALUE;
        String header = "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));

        MockHttpServletResponse response = call(get("/actuator/metrics").header("Authorization", header));

        assertThat(response.getStatus()).isEqualTo(200);
    }

    // Prometheus scrapes without a password, but only through the unpublished metrics port
    @ParameterizedTest
    @CsvSource({"9081,/actuator/prometheus,200", "8081,/actuator/prometheus,401", "9081,/actuator/metrics,401"})
    void metricsAreAnonymousOnlyOnTheMetricsPort(int port, String path, int expectedStatus) throws Exception {
        var request = get(path).with(incoming -> {
            incoming.setLocalPort(port);
            return incoming;
        });

        assertThat(call(request).getStatus()).isEqualTo(expectedStatus);
    }

    // No path and no header exempts a write from the token
    @ParameterizedTest
    @CsvSource({"/open/ping", "/bootui/ping"})
    void aWriteWithoutACsrfTokenIsRefused(String path) throws Exception {
        assertThat(call(post(path)).getStatus()).isEqualTo(403);
    }

    @ParameterizedTest
    @CsvSource({"/actuator/info", "/bootui/ping"})
    void aWriteWithAMatchingCsrfTokenIsAccepted(String path) throws Exception {
        var request = post(path).cookie(new Cookie("XSRF-TOKEN", "token")).header("X-XSRF-TOKEN", "token");

        assertThat(call(request).getStatus()).isEqualTo(200);
    }

    @Test
    void aWriteWithADifferentTokenInTheHeaderIsRefused() throws Exception {
        var request = post("/actuator/info").cookie(new Cookie("XSRF-TOKEN", "token"))
                .header("X-XSRF-TOKEN", "guess");

        assertThat(call(request).getStatus()).isEqualTo(403);
    }

    // Clients and the Swagger page get their token from any read
    @ParameterizedTest
    @CsvSource({"/actuator/health", "/actuator/info"})
    void aReadHandsOutTheCsrfCookie(String path) throws Exception {
        assertThat(call(get(path)).getCookie("XSRF-TOKEN")).isNotNull();
    }

    @Test
    void apiResponsesCarryTheHardenedHeaders() throws Exception {
        MockHttpServletResponse response = call(get(HEALTH_PATH));

        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(response.getHeader("Permissions-Policy")).isEqualTo("geolocation=(), microphone=(), camera=()");
        assertThat(response.getHeader("Cross-Origin-Opener-Policy")).isEqualTo("same-origin");
        assertThat(response.getHeader("Cross-Origin-Resource-Policy")).isEqualTo("cross-origin");
        assertThat(response.getHeader("Cross-Origin-Embedder-Policy")).isEqualTo("require-corp");
        assertThat(response.getHeader("Content-Security-Policy")).contains("default-src 'none'");
    }

    @Test
    void devConsoleUsesTheRelaxedContentSecurityPolicy() throws Exception {
        MockHttpServletResponse response = call(post("/bootui/ping"));

        assertThat(response.getHeader("Content-Security-Policy")).contains("'unsafe-inline'");
    }

    @Test
    void adminUserHasTheActuatorRoleAndAnEncodedPassword() {
        UserDetails admin = userDetailsService.loadUserByUsername(ADMIN_USER);

        assertThat(admin.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList())
                .containsExactly("ROLE_ACTUATOR");
        assertThat(admin.getPassword()).isNotEqualTo(ADMIN_VALUE);
        assertThat(passwordEncoder.matches(ADMIN_VALUE, admin.getPassword())).isTrue();
    }

    // Chat customers carry no cookie, so the widget routes need neither a CSRF token nor a sign-in
    @Test
    void theWidgetRoutesAreOpenToAnyOriginWithoutCsrfOrCookies() throws Exception {
        MockHttpServletResponse write = call(post(WIDGET_PATH).header("Origin", "https://shop.test"));

        assertThat(write.getStatus()).isEqualTo(200);
        assertThat(write.getCookies()).isEmpty();
        assertThat(write.getHeader("Access-Control-Allow-Origin")).isEqualTo("*");
        assertThat(write.getHeader("Access-Control-Allow-Credentials")).isNull();
        assertThat(write.getHeader("Content-Security-Policy")).contains("default-src 'none'");
    }

    @Test
    void aWidgetPreflightIsAnswered() throws Exception {
        MockHttpServletResponse preflight = call(preflight(WIDGET_PATH, "https://shop.test"));

        assertThat(preflight.getStatus()).isEqualTo(200);
        assertThat(preflight.getHeader("Access-Control-Allow-Headers")).containsIgnoringCase("X-Chat-Session");
        assertThat(preflight.getHeader("Access-Control-Max-Age")).isEqualTo("600");
    }

    @Test
    void aWidgetCallWithABadKeycloakTokenIsRefused() throws Exception {
        assertThat(call(post(WIDGET_PATH).header("Authorization", "Bearer nonsense")).getStatus()).isEqualTo(401);
    }

    @Test
    void staffChatRoutesAnswerOnlyTheConfiguredOriginsAndStillNeedAToken() throws Exception {
        MockHttpServletResponse allowed = call(preflight(STAFF_PATH, STAFF_ORIGIN));

        assertThat(allowed.getStatus()).isEqualTo(200);
        assertThat(allowed.getHeader("Access-Control-Allow-Origin")).isEqualTo(STAFF_ORIGIN);
        assertThat(allowed.getHeader("Access-Control-Allow-Credentials")).isNull();
        assertThat(call(preflight(STAFF_PATH, "https://shop.test")).getStatus()).isEqualTo(403);
        assertThat(call(get(STAFF_PATH).header("Origin", STAFF_ORIGIN)).getStatus()).isEqualTo(401);
        // A write without a token and without a CSRF token stays refused
        assertThat(call(post(STAFF_PATH)).getStatus()).isIn(401, 403);
    }

    // The REST API answers only the configured web origins; the chat staff origin is not one of them
    @Test
    void theRestOfTheApiAnswersOnlyTheWebOrigins() throws Exception {
        MockHttpServletResponse refused = call(preflight("/api/v1/me", STAFF_ORIGIN));
        MockHttpServletResponse allowed = call(preflight("/api/v1/me", WEB_ORIGIN));

        assertThat(refused.getStatus()).isEqualTo(403);
        assertThat(refused.getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(allowed.getStatus()).isEqualTo(200);
        assertThat(allowed.getHeader("Access-Control-Allow-Origin")).isEqualTo(WEB_ORIGIN);
        assertThat(allowed.getHeader("Access-Control-Allow-Credentials")).isNull();
        // A call from that origin still needs a token
        assertThat(call(get("/api/v1/me").header("Origin", WEB_ORIGIN)).getStatus()).isEqualTo(401);
    }

    private static MockHttpServletRequestBuilder preflight(String path, String origin) {
        return options(path).header("Origin", origin).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "x-chat-session,content-type");
    }

    @RestController
    static class ProbeController {

        @PostMapping({WIDGET_PATH, STAFF_PATH})
        String chat() {
            return OK;
        }


        @GetMapping({HEALTH_PATH, "/actuator/info", "/actuator/metrics", "/actuator/prometheus"})
        String read() {
            return OK;
        }

        @PostMapping({"/open/ping", "/actuator/info", "/bootui/ping"})
        String write() {
            return OK;
        }
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import(SecurityConfig.class)
    static class TestConfig {

        @Bean
        JwtDecoder jwtDecoder() {
            return token -> {
                throw new BadJwtException("no token is valid here");
            };
        }

        @Bean
        ProbeController probeController() {
            return new ProbeController();
        }
    }
}