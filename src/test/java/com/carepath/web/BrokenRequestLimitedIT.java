package com.carepath.web;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.test.context.TestPropertySource;

/**
 * The same requests with the rate limiter on, as deployed: it reads a body before Spring does. A Redis database of its
 * own, because a bucket keeps the size that the test before gave it.
 */
@TestPropertySource(properties = {"carepath.security.rate-limit.enabled=true", "spring.data.redis.database=1",
        "carepath.security.rate-limit.login-ip.capacity=1000",
        "carepath.security.rate-limit.refresh-ip.capacity=1000",
        "carepath.security.rate-limit.reset-password-ip.capacity=1000",
        "carepath.security.rate-limit.accept-invite-ip.capacity=1000",
        "carepath.security.rate-limit.facility-search-ip.capacity=1000"})
class BrokenRequestLimitedIT extends BrokenRequestIT {

    /** The limiter looks for the account in the body, and refuses one that is too large or not JSON by itself. */
    @Test
    @Override
    void anUpload_isNotAccepted_whateverItsShape(CapturedOutput output) throws Exception {
        String part = "--x\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n";

        assertError(send("POST /api/v1/auth/login", "", UPLOAD), 400, "MALFORMED_REQUEST");
        assertError(send("POST /api/v1/auth/login", part, UPLOAD + "; boundary=x"), 400, "MALFORMED_REQUEST");
        assertError(send("POST /api/v1/auth/login", part + "a".repeat(1_100_000), UPLOAD + "; boundary=x"),
                413, "PAYLOAD_TOO_LARGE");
        assertError(send("PUT /api/v1/me/licence", part, UPLOAD, signedIn), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertNoErrorIn(output);
    }
}
