package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import tools.jackson.databind.json.JsonMapper;

/** Spring Security can refuse a header late, when a controller has already begun its answer. */
class ServerErrorConfigTest {

    private final RequestRejectedHandler handler = new ServerErrorConfig().refusedRequests(new JsonMapper());
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach
    void begun() throws Exception {
        response.getOutputStream().write("half an answer".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aRefusal_replacesWhatWasNotSentYet() throws Exception {
        handler.handle(new MockHttpServletRequest(), response, new RequestRejectedException("x"));

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).startsWith("{").contains("MALFORMED_REQUEST");
    }

    @Test
    void aRefusal_addsNothingToWhatWasSent() throws Exception {
        response.flushBuffer();
        handler.handle(new MockHttpServletRequest(), response, new RequestRejectedException("x"));

        assertThat(response.getContentAsString()).isEqualTo("half an answer");
    }
}
