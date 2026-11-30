package com.carepath.web.dto;

/** Legacy login/accept-invite body: the access token, its lifetime in seconds, and the credential. */
public record AuthResponse(String token, long expiresIn, UserProfileResponse user) {

    @Override
    public String toString() {
        return "AuthResponse[token=[REDACTED], expiresIn=" + expiresIn + ", user=" + user + "]";
    }
}
