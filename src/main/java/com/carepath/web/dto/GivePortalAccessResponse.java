package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** The one-time portal link for the patient. This is the only time it is readable. */
public record GivePortalAccessResponse(String setupLink, OffsetDateTime expiresAt) {

    @Override
    public String toString() {
        return "GivePortalAccessResponse[link redacted]";
    }
}
