package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import jakarta.annotation.security.RolesAllowed;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Every HTTP endpoint in this application either states its own authorization
 * rule or is named, individually, in {@link #PUBLIC_ENDPOINTS} below.
 *
 * <h2>What this catches that the filter chain does not</h2>
 * {@code SecurityConfig} ends in {@code anyRequest().denyAll()}, so a route
 * nobody matched is unreachable rather than public. But the matchers that do
 * grant access are coarse — {@code /api/v1/**} admits any of the six staff roles —
 * and "some staff role" is almost never the intended rule. A new endpoint added
 * under {@code /api/v1} inherits that coarse grant and would otherwise ship with no
 * rule of its own and nothing to say so. This test is what says so.
 *
 * <h2>Why the allowlist lives here</h2>
 * Making an endpoint public means editing this file. That puts the decision in
 * front of a reviewer as a diff to a test named after the guarantee it protects,
 * rather than as one more {@code permitAll()} in a configuration class. The list
 * is also checked in the other direction: an entry that no longer names a real
 * endpoint fails, so it cannot rot into a permission for something that moved.
 *
 * <h2>Classpath scan, not a running context</h2>
 * Endpoints are enumerated by scanning {@code com.carepath} for
 * {@code @Controller} (which {@code @RestController} is meta-annotated with),
 * rather than by reading {@code RequestMappingHandlerMapping} out of a started
 * application context. Two reasons: a started context here needs PostgreSQL and
 * would confine this check to {@code mvn verify} on a machine with Docker, when
 * it should run on every {@code mvn test}; and a context also serves framework
 * controllers ({@code BasicErrorController}, springdoc's resources) whose
 * authorization is the filter chain's business, not this one's. Every controller
 * in this codebase is component-scanned, so the two enumerations agree.
 */
class AuthorizationCoverageTest {

    /** The prefix every route carries: {@code /api} plus the API version (ADR-003). */
    private static final String API_PREFIX = "/api/v1";

    /** The package scanned for controllers — the whole application. */
    private static final String BASE_PACKAGE = "com.carepath";

    /**
     * The complete set of endpoints that may be reached without authorization,
     * as {@code "METHOD /path"}. Each one is also a {@code permitAll()} matcher
     * in {@link SecurityConfig}, named there just as individually.
     *
     * <p>Adding a line here is a decision to expose an endpoint to the internet.
     * The reasoning for each of these is recorded on the matchers in
     * {@code SecurityConfig} and in the endpoints' own javadoc; in short, every
     * one of them is a step someone must take <em>before</em> they can hold a
     * credential, plus the liveness probe.
     */
    private static final Set<String> PUBLIC_ENDPOINTS = Set.of(
            // Liveness. Returns {status, time} and nothing else.
            "GET /api/v1/health",
            // A2: staff sign-in, refresh (cookie) and logout (cookie). Each takes a
            // credential or the refresh cookie; none returns data without one.
            "POST /api/v1/auth/login",
            "POST /api/v1/auth/refresh",
            "POST /api/v1/auth/logout",
            // A2: invite acceptance; the invite token in the body is the credential.
            "POST /api/v1/auth/accept-invite",
            // Forgotten password: whether this server can send email (the same for everyone); asking for a
            // link, which answers the same for every email; and using one, where the token in the body is
            // the credential.
            "GET /api/v1/auth/options",
            "POST /api/v1/auth/forgot-password",
            "POST /api/v1/auth/reset-password",
            // A2: platform sign-in.
            "POST /api/v1/platform/auth/login",
            // #6: platform refresh and sign-out read the operator's refresh cookie; neither
            // returns data without it.
            "POST /api/v1/platform/auth/refresh",
            "POST /api/v1/platform/auth/logout",
            // A7: portal setup and adding a clinic (the one-time link in the body is needed), sign-in,
            // and refresh and sign-out, which read the patient's refresh cookie.
            "POST /api/v1/portal/auth/setup",
            "POST /api/v1/portal/auth/link",
            "POST /api/v1/portal/auth/login",
            "POST /api/v1/portal/auth/refresh",
            "POST /api/v1/portal/auth/logout",
            // A2: the login form's facility lookup; id, name, type and address of
            // VERIFIED facilities only.
            "POST /api/v1/facilities/search");
    // The legacy public endpoints return with their controllers; add each
    // "METHOD /path" here in the same change that adds its permitAll() matcher in
    // SecurityConfig:
    //   A2 (checklist 1.1): staff auth/login, accept-invite, refresh, logout;
    //       facilities/search; all portal/auth/*; platform/auth/login.
    //   A4 (checklist 4): persons/preview.
    //   OUT of Beta scope, do not restore: auth/register-facility, staff/signup.

    /** The annotations that count as a method stating its own rule. */
    private static final List<Class<? extends Annotation>> AUTHORIZATION_ANNOTATIONS =
            List.of(PreAuthorize.class, Secured.class, RolesAllowed.class);

    @Test
    @DisplayName("every request-mapped controller method is annotated or explicitly public")
    void everyEndpointIsAuthorizedOrExplicitlyPublic() {
        List<String> unprotected = new ArrayList<>();

        for (Endpoint endpoint : endpoints()) {
            if (endpoint.hasAuthorizationAnnotation() || PUBLIC_ENDPOINTS.contains(endpoint.key())) {
                continue;
            }
            unprotected.add(endpoint.describe());
        }

        assertThat(unprotected)
                .as("""
                        These endpoints carry no method-level authorization annotation and are not \
                        in PUBLIC_ENDPOINTS. Either annotate the controller method with @PreAuthorize \
                        naming the roles it admits, or — if the endpoint really must be reachable \
                        without a credential — add its "METHOD /path" to PUBLIC_ENDPOINTS in this \
                        file AND a matching permitAll() matcher in SecurityConfig. Do not widen an \
                        existing pattern to cover it.""")
                .isEmpty();
    }

    @Test
    @DisplayName("the public allowlist names only endpoints that still exist")
    void publicAllowlistHasNoStaleEntries() {
        Set<String> live = new TreeSet<>();
        endpoints().forEach(endpoint -> live.add(endpoint.key()));

        Set<String> stale = new LinkedHashSet<>(PUBLIC_ENDPOINTS);
        stale.removeAll(live);

        assertThat(stale)
                .as("""
                        PUBLIC_ENDPOINTS names endpoints that no longer exist. An allowlist entry \
                        that has lost its endpoint is a standing permission for whatever takes that \
                        path next — remove it in the same change that removed or renamed the route.""")
                .isEmpty();
    }

    @Test
    @DisplayName("no endpoint is both annotated and allowlisted as public")
    void noEndpointIsBothAnnotatedAndPublic() {
        List<String> contradictory = endpoints().stream()
                .filter(endpoint -> endpoint.hasAuthorizationAnnotation()
                        && PUBLIC_ENDPOINTS.contains(endpoint.key()))
                .map(Endpoint::describe)
                .toList();

        assertThat(contradictory)
                .as("""
                        These endpoints are listed as public AND carry an authorization annotation. \
                        One of the two is wrong, and which one is not something a reader should have \
                        to guess: a route that needs a role is not public, and a public route should \
                        not pretend to check one.""")
                .isEmpty();
    }

    /**
     * ADR-003: the version is part of every route. A controller mapped outside
     * {@code /api/v1} would be unreachable anyway — no security matcher names it —
     * but it would fail at runtime as a 403, far from the line that caused it.
     * This fails at build time and names the method.
     */
    @Test
    @DisplayName("every endpoint is mapped under /api/v1")
    void everyEndpointIsVersioned() {
        List<String> unversioned = endpoints().stream()
                .filter(endpoint -> !endpoint.path().startsWith(API_PREFIX + "/"))
                .map(Endpoint::describe)
                .toList();

        assertThat(unversioned)
                .as("""
                        These endpoints are not under %s. Every route carries the API version \
                        in its path (ADR-003); map the controller under %s rather than adding a \
                        security matcher for the odd one out.""", API_PREFIX, API_PREFIX)
                .isEmpty();
    }

    /**
     * Guards the enumeration itself. A scan that silently found nothing would make
     * all three tests above pass vacuously — the exact failure mode a coverage test
     * must not have.
     */
    @Test
    @DisplayName("the scan actually finds the application's endpoints")
    void theScanFindsEndpoints() {
        List<Endpoint> endpoints = endpoints();

        assertThat(endpoints)
                .as("controller scan of %s returned nothing; the enumeration is broken, "
                        + "not the application", BASE_PACKAGE)
                .isNotEmpty();
        // Each phase adds its routes here as they arrive (R11); the legacy "> 50
        // endpoints" and POST /api/v1/patients/lookup assertions return in A4.
        assertThat(endpoints).extracting(Endpoint::key)
                .contains("GET /api/v1/health")
                // A1, Task 6 (platform facilities, D10 onboarding):
                .contains("GET /api/v1/platform/facilities",
                        "POST /api/v1/platform/facilities",
                        "POST /api/v1/platform/facilities/{id}/verify",
                        "POST /api/v1/platform/facilities/{id}/reject",
                        "POST /api/v1/platform/facilities/{id}/suspend")
                // A1, Task 7 (clinic staff, users, staff profile; no approve/reject, D11):
                .contains("GET /api/v1/clinic/staff",
                        "GET /api/v1/clinic/staff/pending",
                        "POST /api/v1/clinic/staff/{roleId}/revoke",
                        "GET /api/v1/users/{id}")
                // A9: a staff member's page and their password link.
                .contains("GET /api/v1/clinic/staff/people/{personId}",
                        "POST /api/v1/clinic/staff/people/{personId}/password-link",
                        "GET /api/v1/clinic/staff/former",
                        "POST /api/v1/clinic/staff/people/{personId}/invite",
                        "GET /api/v1/me/profile",
                        "POST /api/v1/auth/change-password")
                // Confirming one's own email with a code.
                .contains("POST /api/v1/me/email-code", "POST /api/v1/me/email-code/confirm")
                // A10: a doctor's own licence.
                .contains("GET /api/v1/me/licence", "PUT /api/v1/me/licence")
                // A10: the operator checks the doctors.
                .contains("GET /api/v1/platform/doctors", "GET /api/v1/platform/doctors/{id}",
                        "POST /api/v1/platform/doctors/{id}/verify", "POST /api/v1/platform/doctors/{id}/reject",
                        "POST /api/v1/platform/doctors/{id}/withdraw")
                .doesNotContain("GET /api/v1/staff/{staffRoleId}/profile")
                // A2: invites, re-invite, cancel.
                .contains("POST /api/v1/users/invite", "POST /api/v1/users/{id}/invite",
                        "POST /api/v1/clinic/staff/{roleId}/cancel")
                // A5: visits.
                .contains("POST /api/v1/patients/{patientId}/visits", "GET /api/v1/patients/{patientId}/visits",
                        "POST /api/v1/visits/{id}/amend", "POST /api/v1/visits/{id}/void")
                // A6: a patient reviews a visit.
                .contains("POST /api/v1/portal/visits/{id}/confirm", "POST /api/v1/portal/visits/{id}/dispute")
                // A8: the patient's PDF.
                .contains("GET /api/v1/portal/history.pdf")
                // A9: who opened the patient's record.
                .contains("GET /api/v1/portal/access-log", "GET /api/v1/clinic/access-log")
                .contains("POST /api/v1/visits/{id}/dispute/responses",
                        "POST /api/v1/visits/{id}/dispute/withdraw")
                .contains("GET /api/v1/clinic/disputes", "GET /api/v1/clinic/disputes/count")
                // Files without an ID.
                .contains("POST /api/v1/patients/without-id", "GET /api/v1/patients/without-id",
                        "POST /api/v1/patients/{id}/identity", "POST /api/v1/patients/{id}/link",
                        "POST /api/v1/patients/{id}/unlink")
                .doesNotContain("GET /api/v1/patients/{id}/access-log")
                .doesNotContain("POST /api/v1/clinic/staff/{roleId}/approve",
                        "POST /api/v1/clinic/staff/{roleId}/reject");
    }

    // ------------------------------------------------------------------
    // Enumeration
    // ------------------------------------------------------------------

    private static List<Endpoint> endpoints() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        // considerMetaAnnotations is on by default, which is what makes this match
        // @RestController (meta-annotated @Controller) as well as @Controller.
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));

        List<Endpoint> endpoints = new ArrayList<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents(BASE_PACKAGE)) {
            Class<?> controller = resolve(candidate.getBeanClassName());
            if (!isApplicationClass(controller)) {
                continue;
            }
            // The container's error fallback (/error) is framework plumbing, not an API
            // endpoint: the filter chains permit the ERROR dispatch so it can render, and
            // it is reachable only by an internal dispatch from a failed request. Like
            // Boot's BasicErrorController it is not subject to this per-method rule or to
            // the /api/v1 prefix; its own IT (ContainerErrorShapeIT) covers its behaviour.
            if (controller == com.carepath.web.ApiErrorController.class) {
                continue;
            }
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                for (String path : paths(controller, mapping)) {
                    for (String httpMethod : httpMethods(mapping)) {
                        endpoints.add(new Endpoint(controller, method, httpMethod, path));
                    }
                }
            }
        }
        endpoints.sort(Comparator.comparing(Endpoint::key));
        return endpoints;
    }

    /**
     * Whether this class is application code rather than a test fixture.
     *
     * <p>The scan walks the whole classpath, which under Surefire includes
     * {@code target/test-classes} — and the test sources do define controllers
     * ({@code LoadSheddingResponseTest.ThrowingController}, for one). Those are
     * scaffolding: they are never registered in the running application, never
     * reachable over HTTP in production, and requiring them to carry an
     * authorization annotation would teach the next person to satisfy this test by
     * annotating a fixture. Filtering on the code source keeps the subject of this
     * test exactly the endpoints the application actually serves.
     */
    private static boolean isApplicationClass(Class<?> type) {
        var codeSource = type.getProtectionDomain().getCodeSource();
        if (codeSource == null || codeSource.getLocation() == null) {
            return false;
        }
        String location = codeSource.getLocation().getPath();
        return !location.contains("test-classes");
    }

    private static Class<?> resolve(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Scanned a controller that will not load: " + className, e);
        }
    }

    /** Class-level prefix joined to each method-level path, normalised. */
    private static List<String> paths(Class<?> controller, RequestMapping mapping) {
        RequestMapping typeMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        List<String> prefixes = typeMapping == null || typeMapping.path().length == 0
                ? List.of("")
                : List.of(typeMapping.path());

        List<String> suffixes = mapping.path().length == 0 ? List.of("") : List.of(mapping.path());

        List<String> combined = new ArrayList<>();
        for (String prefix : prefixes) {
            for (String suffix : suffixes) {
                String joined = (prefix + suffix).replaceAll("//+", "/");
                if (joined.length() > 1 && joined.endsWith("/")) {
                    joined = joined.substring(0, joined.length() - 1);
                }
                combined.add(joined.isEmpty() ? "/" : joined);
            }
        }
        return combined;
    }

    /** The HTTP methods a mapping answers; {@code ANY} when it names none. */
    private static List<String> httpMethods(RequestMapping mapping) {
        if (mapping.method().length == 0) {
            return List.of("ANY");
        }
        return List.of(mapping.method()).stream().map(Enum::name).toList();
    }

    private record Endpoint(Class<?> controller, Method method, String httpMethod, String path) {

        String key() {
            return httpMethod + " " + path;
        }

        boolean hasAuthorizationAnnotation() {
            return AUTHORIZATION_ANNOTATIONS.stream()
                    .anyMatch(annotation -> AnnotatedElementUtils.hasAnnotation(method, annotation));
        }

        String describe() {
            return key() + "  ->  " + controller.getSimpleName() + "." + method.getName() + "()";
        }
    }
}
