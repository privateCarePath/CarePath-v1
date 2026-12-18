package com.carepath.web.dto;

/**
 * A refreshed platform session: the new access token, its lifetime in seconds, and
 * the operator's own email so the screens can show who is signed in after a reload.
 */
public record PlatformSessionResponse(String token, long expiresIn, String email) {

    @Override
    public String toString() {
        return "PlatformSessionResponse[token=[REDACTED], expiresIn=" + expiresIn + ", email=[REDACTED]]";
    }
}
