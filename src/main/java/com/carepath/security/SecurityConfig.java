package com.carepath.security;

import java.util.List;

import jakarta.servlet.DispatcherType;

import tools.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.header.writers.XXssProtectionHeaderWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Application security: four stateless filter chains matched by path — actuator,
 * patient portal, platform admin, staff API — plus method-level authorization,
 * browser response headers, and a strict CORS policy.
 *
 * <h2>Three realms, three API chains — the critical boundary</h2>
 * There are three authentication realms and they must never cross:
 * <ul>
 *   <li>the <strong>patient portal</strong> ({@code /api/v1/portal/**}) accepts only
 *       PATIENT tokens ({@code ROLE_PATIENT});</li>
 *   <li>the <strong>platform admin</strong> ({@code /api/v1/platform/**}) accepts
 *       only PLATFORM_ADMIN tokens ({@code ROLE_PLATFORM_ADMIN}) — a realm
 *       outside the tenant model entirely, with no facility and no path to any
 *       patient, person, visit or document; and</li>
 *   <li>the <strong>staff API</strong> (everything else) accepts only STAFF tokens
 *       ({@code ROLE_ADMIN}/{@code DOCTOR}/{@code NURSE}/{@code RECEPTIONIST}).</li>
 * </ul>
 * This is enforced with separate {@link SecurityFilterChain}s selected by
 * {@code securityMatcher}, each with its own JWT filter and its own required role —
 * <em>not</em> a single shared chain doing role checks. A patient token presented
 * to a staff endpoint is authenticated (as {@code ROLE_PATIENT}) and then denied
 * for lacking a staff role → {@code 403}; a staff token on a portal endpoint is
 * denied for lacking {@code ROLE_PATIENT} → {@code 403}; a platform-admin token is
 * denied everywhere except {@code /api/v1/platform/**}, and a staff or patient token
 * is denied on {@code /api/v1/platform/**} in exactly the same way. Fine-grained
 * rules stay on the service methods via {@code @PreAuthorize}
 * ({@link EnableMethodSecurity}).
 *
 * <h2>Actuator is not public</h2>
 * Management endpoints get their own chain, ahead of both API chains. The health
 * probes stay open (a load balancer must be able to poll them unauthenticated, and
 * they expose only {@code UP}/{@code DOWN} — {@code show-details: never}); every
 * other endpoint, including {@code /actuator/prometheus}, requires HTTP Basic with
 * the {@code MANAGEMENT_PASSWORD} credentials.
 *
 * <h2>Deny by default</h2>
 * Every chain ends in {@code anyRequest().denyAll()}. A route is reachable only
 * because a matcher above names it — being overlooked makes it unreachable, not
 * public and not merely "staff-only". The public endpoints are listed one path
 * and one method at a time rather than by prefix, so opening one is a diff a
 * reviewer can see. Error and async re-dispatches are permitted ahead of the
 * deny so the container's forward to {@code /error} still renders: without that,
 * a plain 404 would come back as a 403.
 *
 * <h2>Browser hardening</h2>
 * Every response carries HSTS, {@code X-Content-Type-Options: nosniff},
 * {@code X-Frame-Options: DENY}, a Content-Security-Policy, and a Referrer-Policy;
 * see {@link #applyCommonHardening}. CORS admits only the exact origins configured
 * in {@code carepath.security.cors.allowed-origins} — never a wildcard.
 *
 * <h2>A0 scope</h2>
 * The JWT, rate-limit and Turnstile filters are not wired until A2, so no request
 * can authenticate yet: every protected path answers 401 through
 * {@link RestAuthenticationEntryPoint}. Chain structure, order, matchers and the
 * {@code denyAll()} endings are otherwise as in the legacy configuration.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(CarePathSecurityProperties.class)
public class SecurityConfig {

    /** The shell documents' CSP for this deployment: Turnstile's origin is admitted only when Turnstile is on. */
    private final String shellContentSecurityPolicy;

    public SecurityConfig(CarePathSecurityProperties properties) {
        this.shellContentSecurityPolicy = shellContentSecurityPolicy(properties.getTurnstile().isEnabled());
    }

    /**
     * Staff roles — the only principals the staff chain admits.
     *
     * <p>This is chain <em>admission</em>, not authorization: holding one of these
     * gets a token past {@code anyRequest()} and no further. What a given role may
     * actually do is decided by {@code @PreAuthorize} on the service methods, which
     * is why LAB_TECHNICIAN and RADIOLOGIST appearing here does not give them
     * patients, visits or clinical facts — those methods name the roles they admit,
     * and neither of the two is among them.
     */
    private static final String[] STAFF_ROLES =
            {"ADMIN", "DOCTOR", "NURSE", "RECEPTIONIST", "LAB_TECHNICIAN", "RADIOLOGIST", "BILLING_OFFICER"};

    // REMOVED in A0 (restored with the clinical-document phase, after A0):
    // STAFF_AND_PATIENT_ROLES, the roles admitted to /api/v1/documents/**.

    /** Realm roles. The legacy PatientPrincipal/PlatformAdminPrincipal constants return with the A2 auth surface. */
    private static final String PATIENT_ROLE = "PATIENT";

    private static final String PLATFORM_ADMIN_ROLE = "PLATFORM_ADMIN";

    /**
     * The OpenAPI spec routes. Both forms are covered: springdoc serves the whole
     * document at {@code /v3/api-docs} and per-group documents beneath it, and a
     * prefix pattern alone does not match the bare path.
     */
    private static final String[] API_DOCS = {"/v3/api-docs", "/v3/api-docs/**"};

    /**
     * The API's Content-Security-Policy. Everything is locked to {@code 'self'} and
     * the two clickjacking/plugin vectors are closed outright: {@code frame-ancestors
     * 'none'} (the CSP-era equivalent of X-Frame-Options: DENY, kept alongside it for
     * older browsers) and {@code object-src 'none'}. {@code form-action 'self'} stops
     * an injected form from posting credentials off-site. No inline style or script
     * of any kind: a JSON response has no business rendering either.
     */
    static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; "
            + "script-src 'self'; "
            + "style-src 'self'; "
            + "img-src 'self' data:; "
            + "font-src 'self'; "
            + "connect-src 'self'; "
            + "object-src 'none'; "
            + "base-uri 'self'; "
            + "form-action 'self'; "
            + "frame-ancestors 'none'";

    /**
     * The policy for the bundled SPA shell's HTML documents ({@code /} and
     * {@code /index.html}) — the only responses a browser renders as a page.
     *
     * <p>The shell styles itself with inline {@code style="…"} attributes, so it
     * cannot run under {@code style-src 'self'}. It used to get {@code style-src
     * 'self' 'unsafe-inline'}, which also admits an injected {@code <style>}
     * element — the CSS-injection vector that can read attribute values out through
     * selectors. This allows inline style <em>attributes</em> only
     * ({@code style-src-attr}) and keeps {@code <style>} elements to {@code 'self'}
     * ({@code style-src-elem}); the shell uses no {@code <style>} element (audit
     * finding L6).
     */
    static final String SHELL_CONTENT_SECURITY_POLICY = shellContentSecurityPolicy(false);

    /** Where Cloudflare Turnstile loads its script and renders its challenge iframe. */
    static final String TURNSTILE_ORIGIN = "https://challenges.cloudflare.com";

    /**
     * The shell policy, optionally admitting Cloudflare Turnstile.
     *
     * <p>With Turnstile on, the widget's origin is added to {@code script-src} (for
     * {@code api.js}) and to a {@code frame-src} that otherwise stays {@code 'self'}
     * (for the challenge iframe), the two values Cloudflare documents
     * (https://developers.cloudflare.com/turnstile/reference/content-security-policy/).
     * Only the shell's documents get it: API responses keep {@link #CONTENT_SECURITY_POLICY},
     * so no JSON response ever admits a third-party script. With Turnstile off the
     * policy is exactly {@code 'self'}-only, as before.
     *
     * <p>Keep in step with {@code shellContentSecurityPolicy} in {@code frontend/vite.config.ts}.
     */
    static String shellContentSecurityPolicy(boolean turnstileEnabled) {
        String scriptSrc = turnstileEnabled ? "'self' " + TURNSTILE_ORIGIN : "'self'";
        return "default-src 'self'; "
                + "script-src " + scriptSrc + "; "
                + "style-src 'self'; "
                + "style-src-elem 'self'; "
                + "style-src-attr 'unsafe-inline'; "
                + "img-src 'self' data:; "
                + "font-src 'self'; "
                + "connect-src 'self'; "
                + (turnstileEnabled ? "frame-src 'self' " + TURNSTILE_ORIGIN + "; " : "")
                + "object-src 'none'; "
                + "base-uri 'self'; "
                + "form-action 'self'; "
                + "frame-ancestors 'none'";
    }

    /**
     * Powerful browser features nothing here uses, switched off for this origin and
     * anything it might embed (audit finding L6).
     */
    static final String PERMISSIONS_POLICY =
            "camera=(), microphone=(), geolocation=(), payment=(), usb=(), "
            + "accelerometer=(), gyroscope=(), magnetometer=(), browsing-topics=()";

    /** The shell's HTML documents: the responses that get {@link #SHELL_CONTENT_SECURITY_POLICY}. */
    private static final RequestMatcher SHELL_DOCUMENTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/"),
            PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/index.html"));

    /**
     * The request firewall in front of every chain: Spring's strict defaults, plus
     * no percent-encoding anywhere in a request's path.
     *
     * <p>Spring decodes the path before it routes, so {@code /api/v1/%70latform/auth/login}
     * would reach the platform sign-in under a spelling that path-keyed checks
     * outside the application may not recognise — the Cloudflare Access
     * application on {@code /api/v1/platform} ({@code deploy/cloudflare/access.tf})
     * above all. No route here needs one: paths are ASCII with numeric ids, and the
     * frontend never encodes them. The query string is not part of
     * {@code getRequestURI()}, so encoded query values still pass. A refused request
     * gets 400 before any filter or controller runs.
     */
    @Bean
    public HttpFirewall httpFirewall() {
        StrictHttpFirewall firewall = new StrictHttpFirewall();
        firewall.getEncodedUrlBlocklist().add("%");
        return firewall;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public JwtService jwtService(CarePathSecurityProperties properties) {
        return new JwtService(properties.getJwt().getSecret(), properties.getJwt().getTtl());
    }

    @Bean
    public AuthenticationEntryPoint restAuthenticationEntryPoint(ObjectMapper objectMapper) {
        return new RestAuthenticationEntryPoint(objectMapper);
    }

    @Bean
    public AccessDeniedHandler restAccessDeniedHandler(ObjectMapper objectMapper) {
        return new RestAccessDeniedHandler(objectMapper);
    }

    /**
     * The single account that may read the non-health management endpoints. It is
     * an in-memory credential deliberately: the monitoring scraper is infrastructure,
     * not a user of the system, and must not exist in {@code app_user} where it would
     * be facility-scoped and appear in staff listings.
     */
    @Bean
    public UserDetailsService actuatorUserDetailsService(
            @Value("${carepath.actuator.username:carepath-monitor}") String username,
            @Value("${carepath.actuator.password:}") String password,
            PasswordEncoder passwordEncoder) {
        return new InMemoryUserDetailsManager(User.withUsername(username)
                .password(passwordEncoder.encode(password))
                .roles("ACTUATOR")
                .build());
    }

    /**
     * CORS: only the exact origins configured for this environment, never a
     * wildcard. Credentials are allowed (the frontend sends a bearer token), which
     * is itself incompatible with {@code *} — so this is both a policy choice and a
     * structural one. An empty origin list means no browser origin is permitted.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource(CarePathSecurityProperties properties) {
        List<String> allowedOrigins = properties.getCors().getAllowedOrigins();

        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PATCH", "PUT", "DELETE", "OPTIONS"));
        // X-Turnstile-Token: the bot-check token on the public sign-in/sign-up forms
        // (TurnstileFilter). Without it here a cross-origin frontend's preflight fails.
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Correlation-Id",
                TurnstileFilter.TOKEN_HEADER));
        // Let a browser client read back the correlation id so a user-reported
        // problem can be tied to the exact server-side request.
        configuration.setExposedHeaders(List.of("X-Correlation-Id", "Retry-After"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/v1/**", configuration);
        return source;
    }

    /**
     * The management chain, matched first. Health probes are open for load
     * balancers (they reveal only UP/DOWN); everything else — metrics included —
     * requires HTTP Basic, so the monitoring surface is never publicly readable.
     */
    @Bean
    @Order(0)
    public SecurityFilterChain actuatorSecurityFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher(EndpointRequest.toAnyEndpoint())
                // CSRF disabled because this chain exposes nothing that changes state,
                // so there is no transition for a forged request to trigger.
                //
                // The justification here is deliberately NOT the bearer-token one used
                // by the three API chains below, and must not be confused with it: this
                // chain authenticates with HTTP Basic (see `httpBasic` at the foot of
                // this method), and Basic *is* an ambient credential — a browser that
                // has cached it for this origin will re-attach it to a cross-site
                // request without being asked, exactly as it would a cookie.
                //
                // What makes that inert is the exposed surface, not the credential.
                // `management.endpoints.web.exposure.include` is health,info,prometheus
                // (application.yml), narrowed to health alone under `prod`, which also
                // sets access.default=none and caps every grant at read-only. All of
                // those are reads, and the same-origin policy stops an attacker reading
                // the response to a cross-origin request anyway.
                //
                // So this holds only while the surface stays read-only. Exposing a
                // write-capable endpoint here — a `loggers` POST, `env`, `shutdown` —
                // voids it, and CSRF protection has to come back alongside.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers(EndpointRequest.to("health")).permitAll()
                        .requestMatchers(EndpointRequest.toAnyEndpoint()).hasRole("ACTUATOR")
                        // Deny by default. Unreachable in practice — the security
                        // matcher above already narrows this chain to actuator
                        // endpoints — but it is what makes the chain's terminal rule
                        // a refusal rather than a grant, so widening the matcher
                        // later cannot silently widen access with it.
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults());
        applyCommonHardening(http);
        return http.build();
    }

    /**
     * The patient portal chain. Matched before the staff chain so
     * {@code /api/v1/portal/**} never falls through to it. Admits only
     * {@code ROLE_PATIENT}; the portal auth endpoints are public.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain portalSecurityFilterChain(HttpSecurity http,
                                                         SessionRevalidator sessionRevalidator,
                                                         RateLimitPolicy rateLimitPolicy,
                                                         TurnstileVerifier turnstileVerifier,
                                                         CarePathSecurityProperties securityProperties,
                                                         ObjectMapper objectMapper,
                                                         JwtService jwtService,
                                                         AuthenticationEntryPoint entryPoint,
                                                         AccessDeniedHandler accessDeniedHandler,
                                                         CorsConfigurationSource corsConfigurationSource) throws Exception {
        http
                .securityMatcher("/api/v1/portal/**")
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                // CSRF disabled because almost everything on this chain is bearer-only:
                // the credential travels in the `Authorization: Bearer` header, which a
                // browser never attaches on its own, so a forged cross-site request
                // arrives unauthenticated and dies on the rules below.
                //
                // Two routes are the exception and need the fuller argument. POST
                // /api/v1/portal/auth/refresh and POST /api/v1/portal/auth/logout read the
                // refresh token from a cookie, and a cookie *is* an ambient credential —
                // a browser attaches it to a cross-site POST without being asked. With
                // CSRF disabled, the only thing standing between those two routes and
                // forgery is `SameSite=Strict` on that cookie (set in PatientRefreshCookie, in
                // the shared `base` builder behind both `issue` and `clear`). Strict
                // makes the browser withhold the cookie from any cross-site request at
                // all, so the forged POST reaches /api/v1/portal/auth carrying no token
                // and is rejected as unauthenticated.
                //
                // That attribute is therefore load-bearing, not hygiene: weakening it to
                // Lax or None, or dropping it, silently re-opens portal refresh and
                // logout to CSRF with nothing else left to catch it. PortalAuthIT asserts
                // SameSite=Strict, so weakening it fails a test rather than shipping quietly.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        // Public portal auth endpoints, named one at a time.
                        // Setup admits whoever holds a one-time link a doctor gave after the
                        // desk checked the patient's card; there is no self-registration (D19), and
                        // a new link stands in for forgot-password.
                        .requestMatchers(HttpMethod.POST, "/api/v1/portal/auth/setup").permitAll()
                        // The same link, for a patient who signs in to add the clinic.
                        .requestMatchers(HttpMethod.POST, "/api/v1/portal/auth/link").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/portal/auth/login").permitAll()
                        // These two read the patient's refresh cookie.
                        .requestMatchers(HttpMethod.POST, "/api/v1/portal/auth/refresh").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/portal/auth/logout").permitAll()
                        // Every other portal endpoint is patient-only; the JWT filter below
                        // already refuses another realm's token.
                        .requestMatchers("/api/v1/portal/**").hasRole(PATIENT_ROLE)
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        http.addFilterBefore(new JwtAuthenticationFilter(jwtService, entryPoint, JwtService.Realm.PATIENT),
                UsernamePasswordAuthenticationFilter.class);
        http.addFilterAfter(new SessionRevalidationFilter(sessionRevalidator, objectMapper),
                JwtAuthenticationFilter.class);
        http.addFilterAfter(new RateLimitFilter(rateLimitPolicy, objectMapper), SessionRevalidationFilter.class);
        http.addFilterAfter(turnstileFilter(securityProperties, turnstileVerifier, objectMapper), RateLimitFilter.class);
        http.addFilterAfter(new AccountRateLimitFilter(rateLimitPolicy, objectMapper), TurnstileFilter.class);
        applyCommonHardening(http);
        return http.build();
    }

    /**
     * The platform-admin chain. Matched before the staff chain so
     * {@code /api/v1/platform/**} never falls through to it. Admits only
     * {@code ROLE_PLATFORM_ADMIN}; a staff or patient token is authenticated but
     * then denied here for lacking that role, yielding a clean 403.
     *
     * <p>The rate limiter (AUTH-R3) is not wired in A0; A2 restores the
     * {@code rateLimitFilter} on this chain (see the note on the filter order below).
     */
    @Bean
    @Order(2)
    public SecurityFilterChain platformAdminSecurityFilterChain(HttpSecurity http,
                                                        SessionRevalidator sessionRevalidator,
                                                        RateLimitPolicy rateLimitPolicy,
                                                        TurnstileVerifier turnstileVerifier,
                                                        CarePathSecurityProperties securityProperties,
                                                        ObjectMapper objectMapper,
                                                                 JwtService jwtService,
                                                                 AuthenticationEntryPoint entryPoint,
                                                                 AccessDeniedHandler accessDeniedHandler,
                                                                 CorsConfigurationSource corsConfigurationSource)
            throws Exception {
        // A0: JwtAuthenticationFilter, RateLimitFilter and TurnstileFilter (and their
        // constructor dependencies) are not wired. A2 restores them.
        http
                .securityMatcher("/api/v1/platform/**")
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                // CSRF disabled. Every protected route here authenticates from the
                // `Authorization: Bearer` header, which a browser never attaches on its
                // own, so a forged cross-site request arrives unauthenticated.
                //
                // The one ambient credential (disadvantage #6) is the operator's refresh
                // cookie. It is Path=/api/v1/platform/auth, so it reaches only
                // /refresh and /logout, and it is SameSite=Strict, which is load-bearing
                // exactly as on the staff chain: a cross-site POST does not carry it. Even
                // if one did, /refresh returns its token in the body, which strict CORS
                // keeps a foreign origin from reading, and /logout only ends the session.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        // A2 (§1.1): platform sign-in, the realm's one public route.
                        .requestMatchers(HttpMethod.POST, "/api/v1/platform/auth/login").permitAll()
                        // #6: refresh and sign-out read the operator's refresh cookie.
                        .requestMatchers(HttpMethod.POST, "/api/v1/platform/auth/refresh").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/platform/auth/logout").permitAll()
                        // Every other platform-admin endpoint requires the role. A staff
                        // or patient token is authenticated but lacks ROLE_PLATFORM_ADMIN,
                        // so it is rejected.
                        .requestMatchers("/api/v1/platform/**").hasRole(PLATFORM_ADMIN_ROLE)
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        http.addFilterBefore(new JwtAuthenticationFilter(jwtService, entryPoint, JwtService.Realm.PLATFORM_ADMIN),
                UsernamePasswordAuthenticationFilter.class);
        http.addFilterAfter(new SessionRevalidationFilter(sessionRevalidator, objectMapper),
                JwtAuthenticationFilter.class);
        http.addFilterAfter(new RateLimitFilter(rateLimitPolicy, objectMapper), SessionRevalidationFilter.class);
        http.addFilterAfter(turnstileFilter(securityProperties, turnstileVerifier, objectMapper), RateLimitFilter.class);
        http.addFilterAfter(new AccountRateLimitFilter(rateLimitPolicy, objectMapper), TurnstileFilter.class);
        applyCommonHardening(http);
        return http.build();
    }

    /**
     * The staff API chain (everything not matched above). Admits only staff roles; a
     * patient token is authenticated (as {@code ROLE_PATIENT}) but then denied here
     * for lacking a staff role. Public staff auth endpoints, the liveness check, and
     * the static SPA are open.
     */
    @Bean
    @Order(3)
    public SecurityFilterChain staffSecurityFilterChain(HttpSecurity http,
                                                        SessionRevalidator sessionRevalidator,
                                                        RateLimitPolicy rateLimitPolicy,
                                                        TurnstileVerifier turnstileVerifier,
                                                        CarePathSecurityProperties securityProperties,
                                                        ObjectMapper objectMapper,
                                                        JwtService jwtService,
                                                        AuthenticationEntryPoint entryPoint,
                                                        AccessDeniedHandler accessDeniedHandler,
                                                        CorsConfigurationSource corsConfigurationSource) throws Exception {
        // A0: JwtAuthenticationFilter, RateLimitFilter and TurnstileFilter (and their
        // constructor dependencies) are not wired. A2 restores them. Legacy note kept:
        // the JWT filter is constructed inline rather than exposed as a @Bean, because a
        // Filter bean would be auto-registered by Spring Boot as a top-level servlet
        // filter as well as being placed in this chain, running it twice.
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                // CSRF disabled because almost everything on this chain is bearer-only:
                // the credential travels in the `Authorization: Bearer` header, which a
                // browser never attaches on its own, so a forged cross-site request
                // arrives unauthenticated and dies on the rules below.
                //
                // Two routes are the exception and need the fuller argument. POST
                // /api/v1/auth/refresh and POST /api/v1/auth/logout read the refresh token
                // from a cookie, and a cookie *is* an ambient credential —
                // a browser attaches it to a cross-site POST without being asked. With
                // CSRF disabled, the only thing standing between those two routes and
                // forgery is `SameSite=Strict` on that cookie (set in RefreshCookie, in
                // the shared `base` builder behind both `issue` and `clear`). Strict
                // makes the browser withhold the cookie from any cross-site request at
                // all, so the forged POST reaches /api/v1/auth carrying no token and is
                // rejected as unauthenticated.
                //
                // That attribute is therefore load-bearing, not hygiene: weakening it to
                // Lax or None, or dropping it, silently re-opens staff refresh and
                // logout to CSRF with nothing else left to catch it. RefreshCookieIT
                // asserts SameSite=Strict on the refresh and logout responses of both
                // realms, so weakening it fails a test rather than shipping quietly.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Error and async re-dispatches are not fresh requests: the
                        // original request was already authorized on its way in, and
                        // denying the container's forward to /error would turn a clean
                        // 404 or 400 into a 403. Permitted first so `denyAll()` below
                        // cannot swallow the error page.
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        // ---- Public, named one at a time ----
                        // Nothing here is a prefix or a wildcard. Making an endpoint
                        // public has to be an added line naming that exact path and
                        // method, which is a reviewable diff; a pattern that quietly
                        // grew to cover a new route would not be.
                        .requestMatchers(HttpMethod.GET, "/api/v1/health").permitAll()
                        // ---- Legacy public entries, NOT active in A0 ----
                        // Each returns with its controller; restore the line (and the
                        // matching AuthorizationCoverageTest.PUBLIC_ENDPOINTS entry) then.
                        // A2 (PORT-CHECKLIST 1.1): staff sign-in, refresh and logout.
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/refresh").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/logout").permitAll()
                        // A2: invite acceptance (the token in the body is the credential).
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/accept-invite").permitAll()
                        // A forgotten password: what the sign-in page can offer, asking for a link (one
                        // answer for every email), and using it (the token in the body is the credential).
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/options").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/forgot-password").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/reset-password").permitAll()
                        // A2: the login form's facility lookup (VERIFIED facilities, safe fields).
                        .requestMatchers(HttpMethod.POST, "/api/v1/facilities/search").permitAll()
                        // A4 (PORT-CHECKLIST 4):
                        //   .requestMatchers(HttpMethod.POST, "/api/v1/persons/preview").permitAll()
                        // OUT of Beta scope (checklist 1.1 note, 12) — do not restore:
                        //   POST /api/v1/auth/register-facility
                        //   POST /api/v1/staff/signup
                        // SPA shell phase (after A0): the six static files, listed
                        // individually and never as a prefix:
                        //   GET /, /index.html, /app.js, /styles.css, /carepath-api.js, /favicon.ico
                        // The OpenAPI spec is admin-only. It is a complete
                        // enumeration of every route, parameter and DTO shape in a
                        // PHI system — the map an attacker would otherwise have to
                        // assemble by probing — so it is not something any
                        // authenticated clinician needs, let alone the public.
                        //
                        // Stated explicitly even though the `/api/v1/**` rule below
                        // would already demand a staff role: "some staff role" is not the
                        // intended rule, and a future permitAll added above this
                        // line for a docs route would otherwise go unnoticed. Under
                        // the prod profile the endpoint is disabled outright
                        // (application-prod.yml) and this matcher matches nothing.
                        .requestMatchers(API_DOCS).hasRole("ADMIN")
                        // REMOVED in A0 (clinical-document phase restores): the
                        // /api/v1/documents/id/** (staff-only, claimed first) and
                        // /api/v1/documents/** (staff and patient) matchers.
                        // The rest of the staff API requires a staff role. A patient
                        // token is authenticated as ROLE_PATIENT and therefore
                        // rejected here. This is chain admission only — which role
                        // may actually call a given route is stated by the
                        // @PreAuthorize on that route's controller method.
                        .requestMatchers("/api/v1/**").hasAnyRole(STAFF_ROLES)
                        // ---- Deny by default ----
                        // Anything not named above is refused outright, rather than
                        // falling through to "some staff role". A new servlet, a
                        // forgotten debug route, a springdoc path that moves — none of
                        // them become reachable by being overlooked.
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        http.addFilterBefore(new JwtAuthenticationFilter(jwtService, entryPoint, JwtService.Realm.STAFF),
                UsernamePasswordAuthenticationFilter.class);
        http.addFilterAfter(new SessionRevalidationFilter(sessionRevalidator, objectMapper),
                JwtAuthenticationFilter.class);
        http.addFilterAfter(new RateLimitFilter(rateLimitPolicy, objectMapper), SessionRevalidationFilter.class);
        http.addFilterAfter(turnstileFilter(securityProperties, turnstileVerifier, objectMapper), RateLimitFilter.class);
        http.addFilterAfter(new AccountRateLimitFilter(rateLimitPolicy, objectMapper), TurnstileFilter.class);
        applyCommonHardening(http);
        return http.build();
    }

    /**
     * The browser-facing response headers every chain shares.
     *
     * <ul>
     *   <li><b>HSTS</b> — a year, including subdomains, so a browser that has seen
     *       the site once refuses to talk to it over plaintext again. The deployment
     *       terminates TLS at the reverse proxy and redirects HTTP→HTTPS there; this
     *       header is what closes the first-request window afterwards.</li>
     *   <li><b>X-Content-Type-Options: nosniff</b> — no MIME sniffing, so a JSON
     *       response carrying attacker-influenced text can never be re-interpreted
     *       as script.</li>
     *   <li><b>X-Frame-Options: DENY</b> — never framed, so patient records cannot
     *       be clickjacked. {@code frame-ancestors 'none'} in the CSP says the same
     *       thing to modern browsers.</li>
     *   <li><b>Content-Security-Policy</b> — see {@link #CONTENT_SECURITY_POLICY}, and
     *       {@link #shellContentSecurityPolicy(boolean)} for the SPA shell's documents.</li>
     *   <li><b>Permissions-Policy</b> — see {@link #PERMISSIONS_POLICY}.</li>
     *   <li><b>Referrer-Policy: no-referrer</b> — the strictest option, chosen
     *       because URLs here contain patient ids: no referrer is ever sent, so an
     *       id cannot leak to a third-party host via a click-out or asset load.</li>
     * </ul>
     */
    private void applyCommonHardening(HttpSecurity http) throws Exception {
        http.headers(headers -> headers
                .httpStrictTransportSecurity(hsts -> hsts
                        .includeSubDomains(true)
                        .maxAgeInSeconds(31_536_000))
                .contentTypeOptions(Customizer.withDefaults())
                .frameOptions(frame -> frame.deny())
                // One CSP per response, chosen by what the response is: the shell's
                // two HTML documents get the shell policy, everything else the strict one.
                .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(SHELL_DOCUMENTS,
                        new StaticHeadersWriter("Content-Security-Policy", shellContentSecurityPolicy)))
                .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(new NegatedRequestMatcher(SHELL_DOCUMENTS),
                        new StaticHeadersWriter("Content-Security-Policy", CONTENT_SECURITY_POLICY)))
                .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", PERMISSIONS_POLICY))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                .xssProtection(xss -> xss.headerValue(XXssProtectionHeaderWriter.HeaderValue.DISABLED))
                .cacheControl(Customizer.withDefaults()));
    }

    @Bean
    public TurnstileVerifier turnstileVerifier(CarePathSecurityProperties properties, ObjectMapper objectMapper) {
        return new SiteverifyTurnstileVerifier(properties.getTurnstile(), objectMapper);
    }

    private static TurnstileFilter turnstileFilter(CarePathSecurityProperties properties, TurnstileVerifier verifier,
                                                   ObjectMapper objectMapper) {
        // Built from properties rather than injected: the WebMvcTest slices import this
        // class alone, without RateLimitConfig's ClientAddressResolver bean.
        ClientAddressResolver clientAddresses = new ClientAddressResolver(properties.getCloudflare().isEnabled(),
                properties.getCloudflare().getIpRanges());
        return new TurnstileFilter(verifier, clientAddresses, objectMapper, properties.getTurnstile().isEnabled());
    }
}
