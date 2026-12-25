package com.carepath.mail;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.carepath.config.MailProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sends through Resend's HTTPS API (https://resend.com/docs/api-reference/emails/send-email). No retry: a
 * person who got nothing asks again. The free plan refuses with 429 past its daily or monthly number.
 */
public class ResendMailSender implements MailSender {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final URI uri;
    private final String apiKey;
    private final String from;
    private final Duration timeout;

    public ResendMailSender(MailProperties properties, ObjectMapper objectMapper) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getTimeout())
                // Honour https.proxyHost & co. where egress must go through a proxy.
                .proxy(ProxySelector.getDefault())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.objectMapper = objectMapper;
        this.uri = URI.create(properties.getResendUrl());
        this.apiKey = properties.getResendApiKey().trim();
        this.from = properties.getFrom().trim();
        this.timeout = properties.getTimeout();
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public void send(String to, Mail mail) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json(to, mail)))
                .build();
        // The request's own timeout ends with the headers, so the whole exchange is waited for here.
        CompletableFuture<HttpResponse<Void>> answer =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding());
        int status;
        try {
            status = answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS).statusCode();
        } catch (TimeoutException ex) {
            answer.cancel(true);
            throw new MailNotSentException("timeout");
        } catch (ExecutionException ex) {
            throw new MailNotSentException("unreachable:" + ex.getCause().getClass().getSimpleName());
        } catch (InterruptedException ex) {
            answer.cancel(true);
            Thread.currentThread().interrupt();
            throw new MailNotSentException("interrupted");
        }
        if (status != 200) {
            throw new MailNotSentException("http-" + status);
        }
    }

    private String json(String to, Mail mail) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("from", from);
        body.put("to", to);
        body.put("subject", mail.subject());
        body.put("text", mail.text());
        body.put("html", mail.html());
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new MailNotSentException("json");
        }
    }
}
