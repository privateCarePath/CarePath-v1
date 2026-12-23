package com.carepath.portal;

import java.time.OffsetDateTime;

import com.carepath.web.dto.PortalAuthResponse;

/** A portal response body plus the raw refresh token, which travels only in the cookie. */
public record IssuedPatientSession(PortalAuthResponse body, String refreshToken, OffsetDateTime refreshExpiresAt) {

    @Override
    public String toString() {
        return "IssuedPatientSession[tokens redacted, refreshExpiresAt=" + refreshExpiresAt + "]";
    }
}
