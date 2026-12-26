package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.carepath.security.TurnstileVerifier.Outcome;
import com.carepath.security.TurnstileVerifier.Verdict;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Siteverify, against a local stub that answers the way Cloudflare documents
 * (https://developers.cloudflare.com/turnstile/get-started/server-side-validation/).
 * The split that matters: a bad token is the visitor's fault (FAILED, 403), while
 * Siteverify down or refusing our secret is ours (UNAVAILABLE, 503) — and neither
 * ever lets the request through.
 */
class SiteverifyTurnstileVerifierTest {

    private static final String SECRET = "0x4AAAAAAA-test-secret";

    private HttpServer server;
    private final AtomicReference<Map<String, String>> lastForm = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = "{\"success\":true}";
    private volatile long delayMillis = 0;

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/siteverify", exchange -> {
            calls.incrementAndGet();
            lastForm.set(parseForm(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    private SiteverifyTurnstileVerifier verifier(List<String> hostnames) {
        CarePathSecurityProperties.Turnstile config = new CarePathSecurityProperties.Turnstile();
        config.setSecretKey(SECRET);
        config.setAllowedHostnames(hostnames);
        config.setTimeout(Duration.ofMillis(500));
        config.setVerifyUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/siteverify");
        return new SiteverifyTurnstileVerifier(config, new ObjectMapper());
    }

    private SiteverifyTurnstileVerifier verifier() {
        return verifier(List.of());
    }

    @Test
    void aGenuineTokenForThisForm_passes_andSendsSecretTokenAndVisitorAddress() {
        body = "{\"success\":true,\"hostname\":\"app.carepath.example\",\"action\":\"staff-login\"}";

        Verdict verdict = verifier().verify("tok en+&=", "203.0.113.7", "staff-login");

        assertThat(verdict.outcome()).isEqualTo(Outcome.PASSED);
        assertThat(lastForm.get())
                .containsEntry("secret", SECRET)
                .containsEntry("response", "tok en+&=")
                .containsEntry("remoteip", "203.0.113.7");
    }

    @Test
    void noVisitorAddress_omitsRemoteip() {
        verifier().verify("token", null, "staff-login");

        assertThat(lastForm.get()).doesNotContainKey("remoteip");
    }

    @Test
    void aTokenSolvedOnAnotherForm_fails() {
        body = "{\"success\":true,\"action\":\"portal-register\"}";

        Verdict verdict = verifier().verify("token", "203.0.113.7", "staff-login");

        assertThat(verdict.outcome()).isEqualTo(Outcome.FAILED);
        assertThat(verdict.reasons()).containsExactly("action-mismatch");
    }

    @Test
    void aResponseWithNoAction_asCloudflaresDummySecretsGive_isNotTreatedAsAMismatch() {
        body = "{\"success\":true,\"hostname\":\"example.com\",\"error-codes\":[]}";

        assertThat(verifier().verify("XXXX.DUMMY.TOKEN.XXXX", null, "staff-login").outcome())
                .isEqualTo(Outcome.PASSED);
    }

    @Test
    void withHostnamesConfigured_aTokenFromAnotherSite_fails_andTheCheckIgnoresCase() {
        body = "{\"success\":true,\"hostname\":\"evil.example\",\"action\":\"staff-login\"}";
        assertThat(verifier(List.of("app.carepath.example")).verify("token", null, "staff-login").reasons())
                .containsExactly("hostname-not-allowed");

        body = "{\"success\":true,\"hostname\":\"APP.carepath.example\",\"action\":\"staff-login\"}";
        assertThat(verifier(List.of("app.carepath.example")).verify("token", null, "staff-login").outcome())
                .isEqualTo(Outcome.PASSED);
    }

    @Test
    void anInvalidOrSpentToken_isTheVisitorsFailure() {
        for (String code : new String[] {"invalid-input-response", "timeout-or-duplicate", "bad-request"}) {
            body = "{\"success\":false,\"error-codes\":[\"" + code + "\"]}";

            Verdict verdict = verifier().verify("token", null, "staff-login");

            assertThat(verdict.outcome()).as(code).isEqualTo(Outcome.FAILED);
            assertThat(verdict.reasons()).containsExactly(code);
        }
    }

    @Test
    void ourSecretRefused_orCloudflareInternalError_isUnavailable_notTheVisitorsFault() {
        for (String code : new String[] {"invalid-input-secret", "missing-input-secret", "internal-error"}) {
            body = "{\"success\":false,\"error-codes\":[\"" + code + "\"]}";

            assertThat(verifier().verify("token", null, "staff-login").outcome())
                    .as(code).isEqualTo(Outcome.UNAVAILABLE);
        }
    }

    @Test
    void anHttpError_orMalformedBody_isUnavailable() {
        status = 502;
        assertThat(verifier().verify("token", null, "staff-login").reasons()).containsExactly("siteverify-http-502");

        status = 200;
        body = "<html>gateway</html>";
        assertThat(verifier().verify("token", null, "staff-login").outcome()).isEqualTo(Outcome.UNAVAILABLE);

        body = "[]";
        assertThat(verifier().verify("token", null, "staff-login").outcome()).isEqualTo(Outcome.UNAVAILABLE);
    }

    @Test
    void aSlowSiteverify_timesOut_asUnavailable() {
        delayMillis = 2_000;

        Verdict verdict = verifier().verify("token", null, "staff-login");

        assertThat(verdict.outcome()).isEqualTo(Outcome.UNAVAILABLE);
        assertThat(verdict.reasons().get(0)).startsWith("siteverify-unreachable:");
    }

    @Test
    void aSuccessFlagThatIsNotTrue_neverPasses() {
        body = "{\"success\":\"yes\",\"error-codes\":[]}";

        assertThat(verifier().verify("token", null, "staff-login").outcome()).isEqualTo(Outcome.FAILED);
    }

    @Test
    void anAnswerWithOddValues_isNoError_andNeverPasses() {
        body = "{\"success\":true,\"action\":{},\"hostname\":[]}";
        assertThat(verifier().verify("token", null, "staff-login").outcome()).isNotEqualTo(Outcome.PASSED);

        body = "{\"success\":false,\"error-codes\":[{},[1],null,7]}";
        assertThat(verifier().verify("token", null, "staff-login").outcome()).isEqualTo(Outcome.FAILED);

        body = "";
        assertThat(verifier().verify("token", null, "staff-login").outcome()).isEqualTo(Outcome.UNAVAILABLE);
    }

    @Test
    void aMissingOrOversizedToken_failsWithoutCallingCloudflare() {
        assertThat(verifier().verify(null, null, "staff-login").reasons()).containsExactly("missing-token");
        assertThat(verifier().verify("  ", null, "staff-login").reasons()).containsExactly("missing-token");
        assertThat(verifier().verify("x".repeat(2049), null, "staff-login").reasons())
                .containsExactly("token-too-long");

        assertThat(calls.get()).isZero();
    }

    @Test
    void noSecretConfigured_isUnavailable_withoutCallingCloudflare() {
        CarePathSecurityProperties.Turnstile config = new CarePathSecurityProperties.Turnstile();
        config.setVerifyUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/siteverify");

        Verdict verdict = new SiteverifyTurnstileVerifier(config, new ObjectMapper())
                .verify("token", null, "staff-login");

        assertThat(verdict.outcome()).isEqualTo(Outcome.UNAVAILABLE);
        assertThat(calls.get()).isZero();
    }

    private static Map<String, String> parseForm(String form) {
        Map<String, String> fields = new HashMap<>();
        for (String pair : form.split("&")) {
            int eq = pair.indexOf('=');
            fields.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return fields;
    }
}
