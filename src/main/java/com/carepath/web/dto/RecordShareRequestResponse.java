package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** What the QR on the doctor's screen holds. This is the only time the link is readable. */
public record RecordShareRequestResponse(String shareLink, OffsetDateTime expiresAt) {

    @Override
    public String toString() {
        return "RecordShareRequestResponse[link redacted]";
    }
}
