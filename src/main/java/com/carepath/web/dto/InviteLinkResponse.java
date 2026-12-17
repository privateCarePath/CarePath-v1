package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** A one-time invite link (D14): returned once, with {@code Cache-Control: no-store}. */
public record InviteLinkResponse(String inviteUrl, OffsetDateTime expiresAt) {

    @Override
    public String toString() {
        return "InviteLinkResponse[inviteUrl=[REDACTED], expiresAt=" + expiresAt + "]";
    }
}
