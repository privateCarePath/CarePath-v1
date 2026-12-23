package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * What giving access did: {@code LINKED}, {@code SETUP_LINK} (the link is returned this once),
 * or {@code CONFIRM_ACCOUNT} (nothing was done yet: ask the patient about the masked email).
 */
public record GivePortalAccessResponse(String outcome, String setupLink, OffsetDateTime expiresAt,
                                       String maskedEmail) {

    public static GivePortalAccessResponse linked() {
        return new GivePortalAccessResponse("LINKED", null, null, null);
    }

    public static GivePortalAccessResponse link(String setupLink, OffsetDateTime expiresAt) {
        return new GivePortalAccessResponse("SETUP_LINK", setupLink, expiresAt, null);
    }

    public static GivePortalAccessResponse confirm(String maskedEmail) {
        return new GivePortalAccessResponse("CONFIRM_ACCOUNT", null, null, maskedEmail);
    }

    @Override
    public String toString() {
        return "GivePortalAccessResponse[outcome=" + outcome + ", link and email redacted]";
    }
}
