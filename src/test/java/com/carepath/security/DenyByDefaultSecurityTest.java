package com.carepath.security;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.DispatcherType;

import com.carepath.web.HealthController;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The staff chain ends in {@code anyRequest().denyAll()}. These are the
 * consequences of that, asserted rather than assumed.
 *
 * <h2>What deny-by-default changed</h2>
 * Before, the chain ended in {@code anyRequest().hasAnyRole(STAFF_ROLES)}: an
 * unmatched path was reachable by any of the six staff roles. Now it is reachable
 * by nobody. That is the point — but it has two edges worth pinning down, and both
 * are tested here:
 *
 * <ul>
 *   <li><b>The static allowlist really is six files.</b> The previous
 *       {@code PathRequest.toStaticResources().atCommonLocations()} also opened
 *       {@code /css/**}, {@code /js/**}, {@code /images/**} and {@code /webjars/**}.
 *       Nothing is served from those, so nothing broke when they went — but
 *       "nothing is served from there <em>today</em>" is not a guarantee, and this
 *       test is what turns it into one.</li>
 *   <li><b>A missing route is still a 404, not a 403.</b> {@code denyAll()} sits
 *       after the {@code /api/v1/**} rule, so an authenticated staff member asking for
 *       a path that does not exist gets the honest answer. If this test starts
 *       failing with 403, the {@code /api/v1/**} matcher has been removed or reordered
 *       and every API route is about to become unreachable.</li>
 * </ul>
 *
 * <h2>A web slice, deliberately</h2>
 * Everything under test lives in the filter chain, so this needs no database and
 * runs under {@code mvn test} on a machine with no Docker — the same reasoning
 * {@code ApiDocsSecurityTest} records. Only {@link HealthController} is mapped,
 * which is what makes the "unmapped path" cases genuinely unmapped.
 *
 * <h2>Reading the status codes</h2>
 * A refusal is <b>401</b> for an anonymous caller (the entry point asks them to
 * authenticate) and <b>403</b> for an authenticated one (they are known and still
 * not allowed). Both mean denied; which one appears depends only on whether a
 * credential was presented.
 */
@WebMvcTest(HealthController.class)
@Import(SecurityConfig.class)
// The chains need SessionRevalidator and RateLimitPolicy (A2), which need beans this
// slice does not load. These tests authenticate with @WithMockUser, never a bearer
// token, and a mocked policy limits no route, so neither filter acts here.
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class})
class DenyByDefaultSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    // ==================================================================
    // The public endpoints still work
    // ==================================================================

    @Test
    @DisplayName("the liveness probe is still anonymously readable")
    void healthIsStillPublic() throws Exception {
        assertThat(statusOf(get("/api/v1/health")))
                .as("GET /api/v1/health is the load balancer's probe and must stay open")
                .isEqualTo(200);
    }

    // ==================================================================
    // Amendment 1: no static path beyond the six resolves
    // ==================================================================

    /**
     * The four prefixes {@code atCommonLocations()} used to open, plus a file at
     * the web root that is not one of the six. None may be reachable.
     *
     * <p>Note what a passing assertion here means: not "the file is missing" (a
     * missing file under a {@code permitAll()} matcher would be a 404) but "the
     * request was refused before anyone looked". 401 is therefore the assertion,
     * and 404 would be a failure — it would mean the path is publicly served and
     * merely happens to be empty right now.
     */
    @ParameterizedTest(name = "{0} is refused")
    @ValueSource(strings = {
            "/css/theme.css",
            "/js/vendor.js",
            "/images/logo.png",
            "/webjars/jquery/jquery.min.js",
            "/public/anything.txt",
            "/static/app.js",
            "/robots.txt",
            "/some-other-file.js"})
    @DisplayName("no static path outside the six explicit ones is served")
    void noOtherStaticPathIsServed(String path) throws Exception {
        assertThat(statusOf(get(path)))
                .as("""
                        %s was served or reported missing rather than refused. Only the six SPA \
                        files named in SecurityConfig may be public; anything else under a static \
                        prefix must be denied, so that dropping a file there later cannot publish \
                        it by accident.""", path)
                .isEqualTo(401);
    }

    // CUT (restored with the SPA shell phase, after A0): theSixPermittedStaticFilesAreServed
    // and theSpaShellIsStillPublic. The shell files are not shipped in A0, so the
    // six GET permits are not active (see the commented block in SecurityConfig).

    // ==================================================================
    // Amendment 2: an unmapped path is a 404, not a 403
    // ==================================================================

    @Test
    @WithMockUser(roles = "DOCTOR")
    @DisplayName("an authenticated staff caller gets 404 for an unmapped /api/v1 path")
    void anUnmappedApiPathIs404ForAnAuthenticatedCaller() throws Exception {
        assertThat(statusOf(get("/api/v1/there-is-no-such-route")))
                .as("""
                        Under denyAll() an unmapped path must still reach the dispatcher and come \
                        back 404. A 403 here means the /api/v1/** matcher no longer precedes \
                        denyAll(), which would make every API route unreachable.""")
                .isEqualTo(404);
    }

    @Test
    @WithMockUser(roles = "DOCTOR")
    @DisplayName("an unmapped path outside /api/v1 is denied outright")
    void anUnmappedPathOutsideTheApiIsDenied() throws Exception {
        assertThat(statusOf(get("/not-an-api-route")))
                .as("""
                        Outside /api/v1 nothing is matched, so denyAll() applies and an authenticated \
                        caller gets 403. This is the deny-by-default behaviour itself: a new \
                        servlet mapped outside /api/v1 is unreachable until someone names it.""")
                .isEqualTo(403);
    }

    /**
     * ADR-003: every route lives under {@code /api/v1}. The unversioned paths that
     * existed before it are not aliases — they match no chain's rules and fall to
     * {@code denyAll()}, exactly like any other path nobody named.
     */
    @ParameterizedTest(name = "{0} is no longer routed")
    @WithMockUser(roles = "DOCTOR")
    @ValueSource(strings = {
            "/api/health",
            "/api/patients/search",
            "/api/portal/me",
            "/api/platform/payers",
            "/api/v2/patients/search"})
    @DisplayName("an unversioned or wrongly versioned API path is denied outright")
    void anUnversionedApiPathIsDenied(String path) throws Exception {
        assertThat(statusOf(get(path)))
                .as("""
                        %s was routed. Only /api/v1/** is matched by the security chains; a path \
                        under /api without the version, or with another version, must fall to \
                        denyAll() so that a stale client fails loudly instead of half-working.""", path)
                .isEqualTo(403);
    }

    @Test
    @DisplayName("an anonymous caller is refused an unmapped path rather than shown a 404")
    void anUnmappedPathIsNotAnExistenceOracleForAnonymous() throws Exception {
        assertThat(statusOf(get("/api/v1/there-is-no-such-route")))
                .as("an anonymous caller must be asked to authenticate, not told what exists")
                .isEqualTo(401);
    }

    // ==================================================================
    // Amendment 2: the ERROR dispatch is permitted
    // ==================================================================

    /**
     * The container's forward to {@code /error} is an ERROR dispatch, and Spring
     * Security filters those by default. Without the
     * {@code dispatcherTypeMatchers(ERROR, ASYNC).permitAll()} line, {@code /error}
     * would fall through to {@code denyAll()} and the framework would render a 403
     * over the top of every 404 and 400 the API produces.
     *
     * <p>MockMvc does not perform the container's error forward on its own, so the
     * dispatch type is set explicitly here. That tests the matcher rather than the
     * container's behaviour — which is the half that lives in this codebase.
     */
    @Test
    @DisplayName("an ERROR dispatch to /error is permitted")
    void theErrorDispatchIsPermitted() throws Exception {
        int status = statusOf(get("/error").with(request -> {
            request.setDispatcherType(DispatcherType.ERROR);
            return request;
        }));

        assertThat(status)
                .as("""
                        An ERROR dispatch must not be refused. A 401 or 403 here means the \
                        dispatcherTypeMatchers permit is missing, and every error response in the \
                        application is about to be replaced by an authorization failure.""")
                .isNotIn(401, 403);
    }

    @Test
    @DisplayName("a direct request to /error is not public")
    void aDirectRequestToErrorIsDenied() throws Exception {
        assertThat(statusOf(get("/error")))
                .as("""
                        The permit above is scoped to the ERROR dispatch type, not to the path. A \
                        caller navigating directly to /error is an ordinary REQUEST dispatch and \
                        gets denied like anything else outside the allowlist.""")
                .isEqualTo(401);
    }

    // ==================================================================
    // The public list is exact: method as well as path
    // ==================================================================

    /**
     * The permits name a method as well as a path. {@code POST /api/v1/health} is not
     * the liveness probe and has no reason to be reachable without a credential.
     */
    @Test
    @DisplayName("a public path is public only for the method it was opened for")
    void aPublicPathIsPublicOnlyForItsMethod() throws Exception {
        assertThat(statusOf(post("/api/v1/health")))
                .as("only GET /api/v1/health is permitted; POST falls to the /api/v1/** staff rule")
                .isEqualTo(401);
    }

    // ==================================================================
    // A1 routes: chain admission (the controllers' @PreAuthorize is covered by
    // AuthorizationCoverageTest and the endpoint ITs)
    // ==================================================================

    @ParameterizedTest(name = "anonymous GET {0} is 401")
    @ValueSource(strings = {
            "/api/v1/clinic/staff",
            "/api/v1/clinic/staff/pending",
            "/api/v1/users/1",
            "/api/v1/clinic/staff/people/1",
            "/api/v1/platform/facilities"})
    @DisplayName("every A1 read route refuses an anonymous caller")
    void a1ReadRoutesRefuseAnonymous(String path) throws Exception {
        assertThat(statusOf(get(path))).isEqualTo(401);
    }

    @ParameterizedTest(name = "anonymous POST {0} is 401")
    @ValueSource(strings = {
            "/api/v1/clinic/staff/1/revoke",
            "/api/v1/clinic/staff/people/1/password-link",
            "/api/v1/platform/facilities",
            "/api/v1/platform/facilities/1/verify",
            "/api/v1/platform/facilities/1/reject",
            "/api/v1/platform/facilities/1/suspend"})
    @DisplayName("every A1 write route refuses an anonymous caller")
    void a1WriteRoutesRefuseAnonymous(String path) throws Exception {
        assertThat(statusOf(post(path))).isEqualTo(401);
    }

    @ParameterizedTest(name = "anonymous POST {0} is 401")
    @ValueSource(strings = {
            "/api/v1/users/invite",
            "/api/v1/users/1/invite",
            "/api/v1/clinic/staff/1/cancel"})
    @DisplayName("every A2 admin route refuses an anonymous caller")
    void a2AdminRoutesRefuseAnonymous(String path) throws Exception {
        assertThat(statusOf(post(path))).isEqualTo(401);
    }

    @ParameterizedTest(name = "POST {0} is reachable without a credential")
    @ValueSource(strings = {
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
            "/api/v1/auth/logout",
            "/api/v1/auth/accept-invite",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/reset-password",
            "/api/v1/facilities/search",
            "/api/v1/platform/auth/login",
            "/api/v1/platform/auth/refresh",
            "/api/v1/platform/auth/logout"})
    @DisplayName("the A2 public routes are permitted (no controller in this slice: 404, never 401/403)")
    void a2PublicRoutesArePermitted(String path) throws Exception {
        assertThat(statusOf(post(path))).isEqualTo(404);
    }

    @Test
    @DisplayName("only POST is public on the A2 auth routes")
    void a2PublicRoutesArePostOnly() throws Exception {
        assertThat(statusOf(get("/api/v1/auth/login"))).isEqualTo(401);
        assertThat(statusOf(get("/api/v1/platform/auth/login"))).isEqualTo(401);
        assertThat(statusOf(get("/api/v1/auth/forgot-password"))).isEqualTo(401);
        assertThat(statusOf(get("/api/v1/auth/reset-password"))).isEqualTo(401);
    }

    @Test
    @DisplayName("the sign-in options are public to read, and only to read")
    void signInOptionsAreGetOnly() throws Exception {
        assertThat(statusOf(get("/api/v1/auth/options"))).isEqualTo(404);
        assertThat(statusOf(post("/api/v1/auth/options"))).isEqualTo(401);
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    @DisplayName("a patient is refused on the staff routes")
    void aPatientIsRefusedOnStaffRoutes() throws Exception {
        assertThat(statusOf(get("/api/v1/clinic/staff"))).isEqualTo(403);
        assertThat(statusOf(get("/api/v1/users/1"))).isEqualTo(403);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("a clinic admin is refused on the platform routes")
    void aClinicAdminIsRefusedOnPlatformRoutes() throws Exception {
        assertThat(statusOf(get("/api/v1/platform/facilities"))).isEqualTo(403);
        assertThat(statusOf(post("/api/v1/platform/facilities/1/verify"))).isEqualTo(403);
    }

    private int statusOf(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse().getStatus();
    }
}
