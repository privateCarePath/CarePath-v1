package com.carepath.web.dto;

/** The platform access token and its lifetime in seconds. The refresh token travels only in its cookie. */
public record PlatformAdminAuthResponse(String token, long expiresIn) {

    @Override
    public String toString() {
        return "PlatformAdminAuthResponse[token=[REDACTED], expiresIn=" + expiresIn + "]";
    }
}
