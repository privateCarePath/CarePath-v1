package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.carepath.support.IntegrationTest;
import com.carepath.support.ResolvedAddressCapture;
import com.carepath.support.ResolvedAddressCapture.Recorder;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Control for {@link ForwardedHeaderStrategyIT}. With Tomcat's default trusted
 * proxies (loopback is one), the very same request is believed: the RemoteIpValve
 * is active, so the non-trusted-peer cases there are meaningful rather than vacuous.
 */
@Import(ResolvedAddressCapture.class)
class ForwardedHeaderTrustedProxyIT extends IntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    Recorder recorded;

    @Test
    void aXForwardedForFromATrustedProxy_isBelieved() throws Exception {
        recorded.reset();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/health"))
                .header("X-Forwarded-For", "198.51.100.99").GET().build();
        HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(recorded.get()).isEqualTo("198.51.100.99");
    }
}
