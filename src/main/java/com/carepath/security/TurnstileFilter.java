package com.carepath.security;

import java.io.IOException;
import java.util.Map;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.carepath.web.dto.ErrorResponse;
import com.carepath.service.GenericError;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Requires a Cloudflare Turnstile token on the public forms bots go after: the
 * three sign-ins (password guessing, credential stuffing), patient registration
 * (the national-ID enumeration oracle), forgot-password (mailing any inbox), and
 * facility and staff sign-up (fake accounts). The browser sends the token in
 * {@value #TOKEN_HEADER}; it is checked with Siteverify before the controller, the
 * database or the password hash is touched.
 *
 * <table>
 *   <caption>Challenged endpoints (all {@code POST}) and the widget action each expects</caption>
 *   <tr><th>Endpoint</th><th>Action</th></tr>
 *   <tr><td>{@code /api/v1/auth/login}</td><td>{@code staff-login}</td></tr>
 *   <tr><td>{@code /api/v1/portal/auth/login}</td><td>{@code portal-login}</td></tr>
 *   <tr><td>{@code /api/v1/platform/auth/login}</td><td>{@code platform-login}</td></tr>
 *   <tr><td>{@code /api/v1/portal/auth/setup}</td><td>{@code portal-setup}</td></tr>
 *   <tr><td>{@code /api/v1/portal/auth/link}</td><td>{@code portal-link}</td></tr>
 *   <tr><td>{@code /api/v1/auth/register-facility}</td><td>{@code register-facility}</td></tr>
 *   <tr><td>{@code /api/v1/staff/signup}</td><td>{@code staff-signup}</td></tr>
 * </table>
 *
 * <p>The frontend keeps the same table ({@code frontend/app/src/lib/turnstile.ts});
 * the two must agree, or that form fails with {@code CHALLENGE_FAILED}.
 *
 * <p><b>Deliberately not challenged:</b> type-ahead endpoints such as facility search
 * and the national-ID preview. A token is single-use, so every keystroke would need
 * a fresh challenge; the per-IP rate limits cover those. Refresh and logout carry a
 * credential already.
 *
 * <p><b>Runs after {@link RateLimitFilter}.</b> Each check is an outbound call to
 * Cloudflare; throttling first means a flood of junk tokens is cut off locally
 * instead of being turned into a flood of Siteverify requests. The per-account limits come after
 * it ({@link AccountRateLimitFilter}).
 *
 * <p>Rejections are uniform and independent of the account named in the body, so
 * they reveal nothing about which accounts exist. The token is never logged.
 */
public class TurnstileFilter extends OncePerRequestFilter {

    /** Request header carrying the widget's token. Allowed by the CORS policy. */
    public static final String TOKEN_HEADER = "X-Turnstile-Token";

    private static final Logger log = LoggerFactory.getLogger(TurnstileFilter.class);

    /**
     * The challenged routes and the widget action each token must carry: the three
     * sign-ins, invite acceptance, asking for and using a staff reset link, portal setup and adding a clinic.
     */
    static final Map<String, String> ACTIONS = Map.of(
            "/api/v1/auth/login", "staff-login",
            "/api/v1/platform/auth/login", "platform-login",
            "/api/v1/auth/accept-invite", "accept-invite",
            "/api/v1/auth/forgot-password", "staff-forgot",
            "/api/v1/auth/reset-password", "staff-reset",
            "/api/v1/portal/auth/login", "portal-login",
            "/api/v1/portal/auth/setup", "portal-setup",
            "/api/v1/portal/auth/link", "portal-link");

    private final TurnstileVerifier verifier;
    private final ClientAddressResolver clientAddresses;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public TurnstileFilter(TurnstileVerifier verifier,
                           ClientAddressResolver clientAddresses,
                           ObjectMapper objectMapper,
                           boolean enabled) {
        this.verifier = verifier;
        this.clientAddresses = clientAddresses;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !enabled || actionFor(request) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String action = actionFor(request);
        TurnstileVerifier.Verdict verdict = verifier.verify(
                request.getHeader(TOKEN_HEADER), clientAddresses.clientAddress(request), action);

        switch (verdict.outcome()) {
            case PASSED -> filterChain.doFilter(request, response);
            case FAILED -> {
                // A routine event (bots, expired widgets): info, not warn.
                log.info("Turnstile challenge failed action={} reasons={}", action, verdict.reasons());
                reject(response, HttpStatus.FORBIDDEN, GenericError.CHALLENGE_FAILED.code(),
                        "The security check did not pass. Please try again.");
            }
            case UNAVAILABLE -> {
                // Our side: Siteverify down or slow, or our secret refused. Every
                // challenged form is refused until it is fixed, so this must page.
                log.error("Turnstile verification unavailable action={} reasons={}", action, verdict.reasons());
                reject(response, HttpStatus.SERVICE_UNAVAILABLE, GenericError.CHALLENGE_UNAVAILABLE.code(),
                        "The security check is temporarily unavailable. Please try again shortly.");
            }
        }
    }

    private static String actionFor(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return null;
        }
        return ACTIONS.get(RoutedPath.of(request));
    }

    private void reject(HttpServletResponse response, HttpStatus status, String code, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(),
                ErrorResponse.withCode(status.value(), status.getReasonPhrase(), message, code));
    }
}
