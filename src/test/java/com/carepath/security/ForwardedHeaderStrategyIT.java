package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.carepath.support.IntegrationTest;
import com.carepath.support.ResolvedAddressCapture;
import com.carepath.support.ResolvedAddressCapture.Recorder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * Audit finding L1 over real HTTP (RANDOM_PORT; MockMvc bypasses Tomcat, so it
 * would never exercise {@code server.request.header.forwarded.strategy: web-server}).
 *
 * <p>Tomcat's RemoteIpValve believes {@code X-Forwarded-For} only from a trusted
 * internal proxy, and by default that set includes loopback, which is where a test
 * client connects from. So this class narrows the trusted set to an address the
 * test never uses: the peer is then a non-trusted one, and a raw
 * {@code X-Forwarded-For} must not change what {@link ClientAddressResolver}
 * returns. {@link ForwardedHeaderTrustedProxyIT} is the control that proves the
 * valve is active at all: from a trusted peer the same header is believed.
 */
@TestPropertySource(properties = "server.tomcat.remoteip.internal-proxies=192\\.0\\.2\\.1")
@Import(ResolvedAddressCapture.class)
class ForwardedHeaderStrategyIT extends IntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    Recorder recorded;

    @BeforeEach
    void reset() {
        recorded.reset();
    }

    @Test
    void aRawXForwardedForFromANonTrustedPeer_doesNotChangeTheResolvedAddress() throws Exception {
        sendWithForwardedFor("198.51.100.99");

        assertThat(recorded.get()).isEqualTo("127.0.0.1");
    }

    @Test
    void rotatingTheHeaderFromANonTrustedPeer_keepsOneKey() throws Exception {
        sendWithForwardedFor("198.51.100.1");
        String first = recorded.get();
        sendWithForwardedFor("198.51.100.2");

        assertThat(recorded.get()).isEqualTo(first).isEqualTo("127.0.0.1");
    }

    private void sendWithForwardedFor(String value) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/health"))
                .header("X-Forwarded-For", value).GET().build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isLessThan(500);
    }
}
