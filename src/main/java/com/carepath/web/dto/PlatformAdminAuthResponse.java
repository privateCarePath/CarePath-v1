package com.carepath.web.dto;

/** The platform access token and its lifetime in seconds. No refresh token in this realm (legacy). */
public record PlatformAdminAuthResponse(String token, long expiresIn) {

    @Override
    public String toString() {
        return "PlatformAdminAuthResponse[token=[REDACTED], expiresIn=" + expiresIn + "]";
    }
}
