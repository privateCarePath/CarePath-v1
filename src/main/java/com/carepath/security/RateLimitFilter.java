package com.carepath.security;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import com.carepath.web.dto.ErrorResponse;
import com.carepath.service.GenericError;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Rate limits the public auth routes before their controllers run (AUTH-R1…R4).
 * Built inline in the staff and platform chains, right after the JWT and
 * revalidation filters; {@link RateLimitPolicy} holds the table.
 *
 * <ul>
 *   <li>A route's body is read once (at most {@value #MAX_BODY_BYTES} bytes) and
 *       replayed to the controller. A larger body is 413, never a way around the
 *       account bucket.</li>
 *   <li>Every bucket of the route is consumed; the first refusal answers 429
 *       {@code RATE_LIMITED} with {@code Retry-After} (that bucket's window).</li>
 *   <li>A fail-closed store that is down answers 503 {@code RATE_LIMIT_UNAVAILABLE}.</li>
 * </ul>
 *
 * <p>No response, log line or exception message here carries a request value
 * (A0 carry: Tomcat logs exception messages).
 */
public class RateLimitFilter extends OncePerRequestFilter {

    static final int MAX_BODY_BYTES = 8 * 1024;

    private final RateLimitPolicy policy;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(RateLimitPolicy policy, ObjectMapper objectMapper) {
        this.policy = policy;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        RateLimitPolicy.Route route = policy.routeFor(request);
        if (route == null) {
            filterChain.doFilter(request, response);
            return;
        }
        byte[] body = new byte[0];
        HttpServletRequest forward = request;
        if (route.needsBody() || request.getContentLengthLong() > 0) {
            if (request.getContentLengthLong() > MAX_BODY_BYTES) {
                write(response, HttpStatus.PAYLOAD_TOO_LARGE, GenericError.PAYLOAD_TOO_LARGE.code(), "The request body is too large", null);
                return;
            }
            body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                write(response, HttpStatus.PAYLOAD_TOO_LARGE, GenericError.PAYLOAD_TOO_LARGE.code(), "The request body is too large", null);
                return;
            }
            forward = new CachedBodyRequest(request, body);
        }
        RateLimitPolicy.Limit refused;
        try {
            refused = policy.consume(route, request, body);
        } catch (RateLimitUnavailableException unavailable) {
            write(response, HttpStatus.SERVICE_UNAVAILABLE, GenericError.RATE_LIMIT_UNAVAILABLE.code(),
                    "The service is temporarily unavailable; please try again shortly", null);
            return;
        }
        if (refused != null) {
            write(response, HttpStatus.TOO_MANY_REQUESTS, GenericError.RATE_LIMITED.code(),
                    "Too many requests; please slow down and try again shortly",
                    Long.toString(Math.max(1, refused.window().toSeconds())));
            return;
        }
        filterChain.doFilter(forward, response);
    }

    private void write(HttpServletResponse response, HttpStatus status, String code, String message, String retryAfter)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (retryAfter != null) {
            response.setHeader(HttpHeaders.RETRY_AFTER, retryAfter);
        }
        objectMapper.writeValue(response.getOutputStream(),
                ErrorResponse.withCode(status.value(), status.getReasonPhrase(), message, code));
    }

    /** Replays a body that was already read. */
    static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            InputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() throws IOException {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return false;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
