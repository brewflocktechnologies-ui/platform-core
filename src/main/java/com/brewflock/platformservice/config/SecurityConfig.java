package com.brewflock.platformservice.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.CrossOriginEmbedderPolicyHeaderWriter.CrossOriginEmbedderPolicy;
import org.springframework.security.web.header.writers.CrossOriginOpenerPolicyHeaderWriter.CrossOriginOpenerPolicy;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;

import java.io.IOException;
import java.util.List;

@Configuration
public class SecurityConfig {

    // Strict policy for the JSON API: nothing may be loaded or framed
    private static final String API_CSP =
            "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; "
                    + "object-src 'none'; form-action 'none'";

    // Relaxed policy ONLY for browser UIs that need their own scripts/styles/images:
    // the BootUI developer console (local Maven profile) and the Swagger UI (OpenAPI docs).
    // Still same-origin only: no third-party sources, no framing.
    private static final String UI_CSP =
            "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
                    + "img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; object-src 'none'";

    private static final String PERMISSIONS_POLICY = "geolocation=(), microphone=(), camera=()";

    /** BootUI developer console. Only matches when BootUI is on the classpath (local Maven profile). */
    @Bean
    @Order(1)
    public SecurityFilterChain devConsoleSecurityChain(HttpSecurity http) {
        http
                .securityMatcher("/bootui", "/bootui/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                // The console sends the XSRF-TOKEN cookie back in a header on every write
                .csrf(csrf -> csrf.spa())
                .headers(headers -> applyCommonHeaders(headers, UI_CSP));
        return http.build();
    }

    /**
     * OpenAPI docs: Swagger UI + the generated spec. Gets the relaxed UI policy so the page can render.
     * Only the docs paths are matched, so the real API keeps the strict policy below.
     * Switch it off (together with springdoc itself) in production with:
     *   springdoc.swagger-ui.enabled=false
     *   springdoc.api-docs.enabled=false
     *   app.docs.enabled=false
     * Loading the page sets the CSRF cookie that "Try it out" sends back on writes.
     */
    @Bean
    @Order(2)
    @ConditionalOnProperty(name = "app.docs.enabled", havingValue = "true", matchIfMissing = true)
    public SecurityFilterChain docsSecurityChain(HttpSecurity http) {
        http
                .securityMatcher("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs", "/v3/api-docs/**")
                .csrf(csrf -> csrf.spa())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .headers(headers -> applyCommonHeaders(headers, UI_CSP));
        return http.build();
    }

    /**
     * Chat customers, on any website. No cookie is read or set, so there is nothing for CSRF to ride on; the
     * application checks the session token and the widget site's origins. A Keycloak token is optional.
     */
    @Bean
    @Order(3)
    public SecurityFilterChain chatWidgetSecurityChain(HttpSecurity http) {
        CorsConfiguration anyOrigin = cors(List.of("*"));
        http
                .securityMatcher("/api/v1/chat/widget/**")
                .cors(cors -> cors.configurationSource(request -> anyOrigin))
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        statelessWithBearerTokens(http);
        return http.build();
    }

    /**
     * Published design-system files, fonts and settings: public, read only, for any website. No cookie and no token
     * is read (an Authorization header is ignored), so there is nothing for CSRF or a session to ride on; the
     * application serves only what a published version names, and finds the tenant itself.
     */
    @Bean
    @Order(4)
    public SecurityFilterChain publicDesignSecurityChain(HttpSecurity http) {
        var publicReads = new CorsConfiguration();
        publicReads.setAllowedOrigins(List.of("*"));
        publicReads.setAllowedMethods(List.of("GET", "HEAD", "OPTIONS"));
        publicReads.setMaxAge(600L);
        http
                .securityMatcher("/api/v1/public/**")
                .cors(cors -> cors.configurationSource(request -> publicReads))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/public/**").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.HEAD, "/api/v1/public/**").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.OPTIONS, "/api/v1/public/**").permitAll()
                        .anyRequest().denyAll())
                .headers(headers -> {
                    applyCommonHeaders(headers, API_CSP);
                    applyCrossOriginHeaders(headers);
                });
        return http.build();
    }

    /**
     * Chat's staff routes: the REST API's rules, and their pages may be on the origins of CHAT_STAFF_ORIGINS. No
     * other path answers another origin.
     */
    @Bean
    @Order(5)
    public SecurityFilterChain chatStaffSecurityChain(HttpSecurity http,
            @Value("${app.chat.staff-origins:}") List<String> staffOrigins) {
        CorsConfiguration staff = cors(staffOrigins);
        http
                .securityMatcher("/api/v1/chat/**")
                .cors(cors -> cors.configurationSource(request -> staff))
                .csrf(csrf -> csrf.spa())
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .anyRequest().authenticated());
        statelessWithBearerTokens(http);
        return http.build();
    }

    /**
     * The REST API: stateless, a Keycloak access token on every call. Signature, expiry, issuer, audience and
     * token type are checked by the decoder. CSRF stays on for cookie-style requests; Spring exempts
     * requests that carry a bearer token.
     */
    @Bean
    @Order(6)
    public SecurityFilterChain restApiSecurityChain(HttpSecurity http,
            @Value("${app.web.origins:}") List<String> webOrigins) {
        CorsConfiguration web = cors(webOrigins);
        http
                .securityMatcher("/api/**")
                .cors(cors -> cors.configurationSource(request -> web))
                .csrf(csrf -> csrf.spa())
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // These name the tenant in the path but are for its members, who are verified per call
                        .requestMatchers("/api/v1/tenants/*/entitlements", "/api/v1/tenants/*/capabilities/*",
                                "/api/v1/tenants/*/support-settings").authenticated()
                        // Tenant lifecycle and plans are for platform administrators
                        .requestMatchers("/api/v1/tenants", "/api/v1/tenants/**", "/api/v1/platform/**",
                                "/api/v1/design-systems/catalog")
                        .hasRole(PlatformRoles.ADMIN)
                        .anyRequest().authenticated());
        statelessWithBearerTokens(http);
        return http.build();
    }

    // Credentials (cookies) are never allowed cross-origin
    private static CorsConfiguration cors(List<String> origins) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(origins);
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Chat-Session", "X-Tenant-ID", "Idempotency-Key"));
        cors.setMaxAge(600L);
        return cors;
    }

    /** What both API chains share: no session, Keycloak access tokens, problem details and the headers. */
    private void statelessWithBearerTokens(HttpSecurity http) {
        var bearerChallenge = new BearerTokenAuthenticationEntryPoint();
        AuthenticationEntryPoint unauthenticated = (request, response, failure) -> {
            // Sets the status and the WWW-Authenticate header
            bearerChallenge.commence(request, response, failure);
            writeProblem(response, 401, "Unauthorized", "A valid access token is required");
        };
        AccessDeniedHandler forbidden = (request, response, failure) -> {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            writeProblem(response, 403, "Forbidden", "Access denied");
        };
        http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(server -> server
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(PlatformRoles.converter()))
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(forbidden))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(forbidden))
                .headers(headers -> {
                    applyCommonHeaders(headers, API_CSP);
                    applyCrossOriginHeaders(headers);
                });
    }

    // RFC 9457. Every value is a constant: nothing from the request or the token is echoed
    private static void writeProblem(HttpServletResponse response, int status, String title, String detail)
            throws IOException {
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status
                + ",\"detail\":\"" + detail + "\"}");
    }

    /** Everything else: the actuator. */
    @Bean
    @Order(7)
    public SecurityFilterChain apiSecurityChain(HttpSecurity http,
                                                @Value("${app.metrics.port:0}") int metricsPort) {
        http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No exemptions: every write echoes the XSRF-TOKEN cookie in the X-XSRF-TOKEN header
                .csrf(csrf -> csrf.spa())
                .httpBasic(Customizer.withDefaults())
                .authorizeHttpRequests(auth -> auth
                        // Rendering an error keeps its status; without this a 403 turns into a 401
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // Only the safe actuator endpoints are public
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        // Prometheus, on the unpublished metrics port only (see TelemetryConfig)
                        .requestMatchers(request -> metricsPort > 0 && request.getLocalPort() == metricsPort
                                && "/actuator/prometheus".equals(request.getRequestURI())).permitAll()
                        // Every other actuator endpoint requires authentication
                        .requestMatchers("/actuator/**").authenticated()
                        // Nothing else is served. A new path must be opened here on purpose
                        .anyRequest().denyAll())
                .headers(headers -> {
                    applyCommonHeaders(headers, API_CSP);
                    applyCrossOriginHeaders(headers);
                });
        return http.build();
    }

    private void applyCommonHeaders(HeadersConfigurer<HttpSecurity> headers, String csp) {
        headers
                .frameOptions(frame -> frame.deny())
                .contentSecurityPolicy(policy -> policy.policyDirectives(csp))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", PERMISSIONS_POLICY));
    }

    // Browser isolation headers (Pentesting PT-A05-021, 022, 068). API chain only, so BootUI and Swagger UI are unaffected.
    // Allow PATCH requests from same origin
    private void applyCrossOriginHeaders(HeadersConfigurer<HttpSecurity> headers) {
        headers
                .crossOriginOpenerPolicy(policy -> policy.policy(CrossOriginOpenerPolicy.SAME_ORIGIN))
                .crossOriginResourcePolicy(policy -> policy.policy(CrossOriginResourcePolicy.CROSS_ORIGIN))
                .crossOriginEmbedderPolicy(policy -> policy.policy(CrossOriginEmbedderPolicy.REQUIRE_CORP));
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * Explicit user for protected actuator endpoints. Defining this bean stops Spring Boot from
     * creating its auto-generated random password.
     */
    @Bean
    public UserDetailsService userDetailsService(
            PasswordEncoder passwordEncoder,
            @Value("${app.security.admin.username:admin}") String username,
            @Value("${app.security.admin.password}") String password) {
        UserDetails admin = User.withUsername(username)
                .password(passwordEncoder.encode(password))
                .roles("ACTUATOR")
                .build();
        return new InMemoryUserDetailsManager(admin);
    }
}
