package com.carepath.security;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Checks a Turnstile token with Cloudflare's Siteverify API
 * (https://developers.cloudflare.com/turnstile/get-started/server-side-validation/).
 *
 * <p>A token passes only if Siteverify says {@code success}, <em>and</em> it was
 * issued for the action this endpoint expects (so a token solved on one form cannot
 * be spent on another), <em>and</em>, when hostnames are configured, on one of them
 * (so a token minted on a site that embeds our public site key is refused).
 * Cloudflare's dummy test secrets answer without an {@code action}; only an action
 * that is present is compared.
 *
 * <p>Failures are split by whose fault they are. A bad, expired or spent token is
 * the visitor's — {@link TurnstileVerifier.Outcome#FAILED FAILED}. Siteverify down,
 * slow or erroring, or refusing <em>our</em> secret, is ours —
 * {@link TurnstileVerifier.Outcome#UNAVAILABLE UNAVAILABLE}, so the operator sees a
 * 503 and an error log instead of every visitor being told they look like a bot.
 */
public class SiteverifyTurnstileVerifier implements TurnstileVerifier {

    /** Siteverify's own documented upper bound; anything longer is not a token. */
    static final int MAX_TOKEN_LENGTH = 2048;

    /** Error codes that mean our configuration or Cloudflare is at fault, not the visitor. */
    private static final Set<String> SERVER_SIDE_ERRORS =
            Set.of("missing-input-secret", "invalid-input-secret", "internal-error");

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final URI verifyUri;
    private final String secretKey;
    private final List<String> allowedHostnames;
    private final Duration timeout;

    public SiteverifyTurnstileVerifier(CarePathSecurityProperties.Turnstile config, ObjectMapper objectMapper) {
        this(HttpClient.newBuilder()
                        .connectTimeout(config.getTimeout())
                        // Honour https.proxyHost & co. where egress must go through a proxy.
                        .proxy(ProxySelector.getDefault())
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                objectMapper, config);
    }

    SiteverifyTurnstileVerifier(HttpClient httpClient, ObjectMapper objectMapper,
                                CarePathSecurityProperties.Turnstile config) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.verifyUri = URI.create(config.getVerifyUrl());
        this.secretKey = config.getSecretKey();
        this.allowedHostnames = config.getAllowedHostnames().stream()
                .map(host -> host.toLowerCase(java.util.Locale.ROOT))
                .toList();
        this.timeout = config.getTimeout();
    }

    @Override
    public Verdict verify(String token, String remoteIp, String expectedAction) {
        if (token == null || token.isBlank()) {
            return Verdict.failed(List.of("missing-token"));
        }
        if (token.length() > MAX_TOKEN_LENGTH) {
            return Verdict.failed(List.of("token-too-long"));
        }
        if (secretKey == null || secretKey.isBlank()) {
            // Startup refuses this in a real environment; in dev it is a
            // misconfiguration to report, not a visitor to blame.
            return Verdict.unavailable(List.of("secret-not-configured"));
        }

        Map<String, String> form = new LinkedHashMap<>();
        form.put("secret", secretKey);
        form.put("response", token);
        if (remoteIp != null && !remoteIp.isBlank()) {
            form.put("remoteip", remoteIp);
        }

        HttpRequest request = HttpRequest.newBuilder(verifyUri)
                .timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(formEncode(form)))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException ex) {
            // Includes HttpTimeoutException. The exception text can carry the URL
            // but never the form body, so the class name is enough here.
            return Verdict.unavailable(List.of("siteverify-unreachable:" + ex.getClass().getSimpleName()));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Verdict.unavailable(List.of("siteverify-interrupted"));
        }

        if (response.statusCode() != 200) {
            return Verdict.unavailable(List.of("siteverify-http-" + response.statusCode()));
        }

        JsonNode body;
        try {
            body = objectMapper.readTree(response.body());
        } catch (JacksonException ex) {
            return Verdict.unavailable(List.of("siteverify-malformed-response"));
        }
        if (body == null || !body.isObject()) {
            return Verdict.unavailable(List.of("siteverify-malformed-response"));
        }

        if (!body.path("success").asBoolean(false)) {
            List<String> codes = errorCodes(body);
            boolean ourFault = codes.stream().anyMatch(SERVER_SIDE_ERRORS::contains);
            return ourFault ? Verdict.unavailable(codes) : Verdict.failed(codes);
        }

        List<String> mismatches = new ArrayList<>();
        JsonNode action = body.get("action");
        if (action != null && !action.isNull() && !expectedAction.equals(action.asString(""))) {
            mismatches.add("action-mismatch");
        }
        if (!allowedHostnames.isEmpty()) {
            String hostname = body.path("hostname").asString("").toLowerCase(java.util.Locale.ROOT);
            if (!allowedHostnames.contains(hostname)) {
                mismatches.add("hostname-not-allowed");
            }
        }
        return mismatches.isEmpty() ? Verdict.passed() : Verdict.failed(mismatches);
    }

    private static List<String> errorCodes(JsonNode body) {
        List<String> codes = new ArrayList<>();
        JsonNode node = body.get("error-codes");
        if (node != null && node.isArray()) {
            node.forEach(code -> codes.add(code.asString("")));
        }
        if (codes.isEmpty()) {
            codes.add("unsuccessful");
        }
        return codes;
    }

    private static String formEncode(Map<String, String> form) {
        return form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
