package com.carepath.service;

import java.time.OffsetDateTime;

/** A freshly issued invite: the one-time link and when it expires. The link is never logged. */
public record IssuedInvite(String inviteUrl, OffsetDateTime expiresAt) {

    @Override
    public String toString() {
        return "IssuedInvite[inviteUrl=[REDACTED], expiresAt=" + expiresAt + "]";
    }
}
