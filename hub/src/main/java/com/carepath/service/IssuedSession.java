package com.carepath.service;

/** A response body plus the raw refresh token, which travels only in the cookie. */
public record IssuedSession<T>(T body, String refreshToken) {

    @Override
    public String toString() {
        return "IssuedSession[body=" + body + ", refreshToken=[REDACTED]]";
    }
}
