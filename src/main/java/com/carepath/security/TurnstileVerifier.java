package com.carepath.security;

import java.util.List;

/**
 * Checks a Cloudflare Turnstile token. The only production implementation is
 * {@link SiteverifyTurnstileVerifier}; the interface exists so {@link TurnstileFilter}
 * can be tested without the network.
 */
public interface TurnstileVerifier {

    /**
     * @param token          the token the widget produced, as the client sent it
     * @param remoteIp       the visitor's address (the same one rate limits key on),
     *                       or {@code null}
     * @param expectedAction the action the widget must have been rendered with for
     *                       this endpoint
     */
    Verdict verify(String token, String remoteIp, String expectedAction);

    /** What to do with the request. */
    enum Outcome {
        /** A genuine, unspent token for this form: let the request through. */
        PASSED,
        /** No token, a bad, spent or expired one, or one for another form or site: 403. */
        FAILED,
        /**
         * Siteverify could not give an answer — unreachable, too slow, an error
         * response, or our own secret refused. Fails closed with 503: a bot check
         * that lets everything through whenever it cannot be reached is no check.
         */
        UNAVAILABLE
    }

    /**
     * The outcome plus Siteverify's error codes (or our own reason), for the log
     * line only. Never carries the token or the secret.
     */
    record Verdict(Outcome outcome, List<String> reasons) {

        public static Verdict passed() {
            return new Verdict(Outcome.PASSED, List.of());
        }

        public static Verdict failed(List<String> reasons) {
            return new Verdict(Outcome.FAILED, List.copyOf(reasons));
        }

        public static Verdict unavailable(List<String> reasons) {
            return new Verdict(Outcome.UNAVAILABLE, List.copyOf(reasons));
        }
    }
}
