package com.carepath.web.dto;

/** The patient access token and its lifetime in seconds. The refresh token travels only in its cookie. */
public record PortalAuthResponse(String token, long expiresIn) {

    @Override
    public String toString() {
        return "PortalAuthResponse[token=[REDACTED], expiresIn=" + expiresIn + "]";
    }
}
