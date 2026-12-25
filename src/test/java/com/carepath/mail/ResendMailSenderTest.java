package com.carepath.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import com.carepath.config.MailProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Sending through Resend, against a local stub that answers as its API documents. */
@Timeout(20)
class ResendMailSenderTest {

    private static final String KEY = "re_test_key_0123456789";
    private static final String TO = "hana@clinic.test";
    private static final Mail MAIL = new Mail("كود CarePath", "النص 123456", "<p>النص</p>");

    private final AtomicReference<JsonNode> sent = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile HttpHandler answer = exchange -> answer(exchange, 200, "{\"id\":\"1\"}");
    private HttpServer server;

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(run -> {
            Thread thread = new Thread(run, "resend-stub");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/emails", exchange -> {
            authorization.set(exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("Authorization"));
            sent.set(new ObjectMapper().readTree(exchange.getRequestBody().readAllBytes()));
            answer.handle(exchange);
        });
        server.start();
    }

    @AfterEach
    void stopStub() {
        release.countDown();
        server.stop(0);
    }

    @Test
    void sendsTheMail() {
        assertThatCode(() -> sender().send(TO, MAIL)).doesNotThrowAnyException();

        assertThat(authorization.get()).isEqualTo("POST Bearer " + KEY);
        assertThat(sent.get().get("from").asText()).isEqualTo("CarePath <no-reply@carepath.test>");
        assertThat(sent.get().get("to").asText()).isEqualTo(TO);
        assertThat(sent.get().get("subject").asText()).isEqualTo(MAIL.subject());
        assertThat(sent.get().get("text").asText()).isEqualTo(MAIL.text());
        assertThat(sent.get().get("html").asText()).isEqualTo(MAIL.html());
        assertThat(sender().enabled()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 401, 422, 429, 500})
    void anyOtherAnswer_isNotSent_andNamesNeitherKeyNorAddress(int status) {
        // Their error text may quote the address, so only the status is kept.
        answer = exchange -> answer(exchange, status, "{\"message\":\"" + TO + " refused\"}");

        assertThatThrownBy(() -> sender().send(TO, MAIL)).isInstanceOf(MailNotSentException.class)
                .hasMessage("http-" + status).hasNoCause();
    }

    @Test
    void aDroppedConnection_isNotSent() {
        answer = HttpExchange::close;
        assertNotSent();
    }

    @Test
    void anAnswerSlowerThanTheTimeout_isNotSent() {
        answer = exchange -> await();
        assertNotSent();
    }

    /** The headers came in time and the rest never does: the wait still ends. */
    @Test
    void anAnswerThatNeverFinishes_isNotSent() {
        answer = exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            await();
        };
        assertNotSent();
    }

    private void assertNotSent() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> sender().send(TO, MAIL)).isInstanceOf(MailNotSentException.class)
                .hasMessageNotContainingAny(TO, KEY).hasNoCause();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    private void await() {
        try {
            release.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private ResendMailSender sender() {
        MailProperties properties = new MailProperties();
        properties.setResendApiKey(KEY);
        properties.setFrom("CarePath <no-reply@carepath.test>");
        properties.setTimeout(Duration.ofMillis(500));
        properties.setResendUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/emails");
        return new ResendMailSender(properties, new ObjectMapper());
    }
}
