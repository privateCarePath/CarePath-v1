package com.carepath.web.dto;

/** Legacy refresh body; the new refresh token travels only in the cookie. */
public record TokenPairResponse(String accessToken, long expiresIn) {

    @Override
    public String toString() {
        return "TokenPairResponse[accessToken=[REDACTED], expiresIn=" + expiresIn + "]";
    }
}
