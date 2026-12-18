package com.carepath.service;

import java.time.OffsetDateTime;

/**
 * A platform response body plus the raw refresh token and when it expires. The
 * token travels only in the cookie, whose Max-Age is cut from {@code refreshExpiresAt}.
 */
public record IssuedPlatformSession<T>(T body, String refreshToken, OffsetDateTime refreshExpiresAt) {

    @Override
    public String toString() {
        return "IssuedPlatformSession[body=" + body + ", refreshToken=[REDACTED], refreshExpiresAt="
                + refreshExpiresAt + "]";
    }
}
