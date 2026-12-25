package com.carepath.security;

import java.util.List;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The calls a PENDING clinic's admin may make while the platform reviews the clinic
 * (disadvantage #4): its status, the team list, inviting and taking back invites, and
 * the admin's own profile and licence. Everything else stays refused by {@link FacilityVerificationFilter}.
 *
 * <p>An allowlist of exact method + path pairs, matched against the raw request path
 * within the context: no trailing slash, no extra or empty segments, ids are digits.
 * A path that is not exactly one of these is refused, however it is spelled. Adding an
 * entry here opens that endpoint to unverified clinics; {@code PendingClinicGateIT} walks
 * every endpoint and fails until its list says the same.
 */
public final class PendingClinicSetup {

    private record Entry(String method, Pattern path) {
    }

    private static final String ID = "[0-9]{1,18}";

    private static final List<Entry> SETUP = List.of(
            new Entry("GET", Pattern.compile("/api/v1/clinic/status")),
            new Entry("GET", Pattern.compile("/api/v1/clinic/staff")),
            new Entry("GET", Pattern.compile("/api/v1/clinic/staff/pending")),
            new Entry("POST", Pattern.compile("/api/v1/clinic/staff/" + ID + "/cancel")),
            new Entry("POST", Pattern.compile("/api/v1/users/invite")),
            new Entry("POST", Pattern.compile("/api/v1/users/" + ID + "/invite")),
            new Entry("GET", Pattern.compile("/api/v1/users/" + ID)),
            new Entry("GET", Pattern.compile("/api/v1/me/profile")),
            new Entry("GET", Pattern.compile("/api/v1/me/licence")),
            new Entry("PUT", Pattern.compile("/api/v1/me/licence")),
            new Entry("POST", Pattern.compile("/api/v1/me/email-code")),
            new Entry("POST", Pattern.compile("/api/v1/me/email-code/confirm")),
            new Entry("POST", Pattern.compile("/api/v1/auth/change-password")));

    private PendingClinicSetup() {
    }

    /** Whether this request is one of the setup calls. */
    public static boolean allows(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath() == null ? "" : request.getContextPath();
        if (uri == null || !uri.startsWith(context)) {
            return false;
        }
        String path = uri.substring(context.length());
        String method = request.getMethod();
        return SETUP.stream().anyMatch(e -> e.method().equals(method) && e.path().matcher(path).matches());
    }
}
