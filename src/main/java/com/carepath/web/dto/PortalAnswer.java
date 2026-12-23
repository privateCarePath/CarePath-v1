package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** The clinic's answer to a report, as the patient reads it. It never names a staff member. */
public record PortalAnswer(String kind, String body, OffsetDateTime createdAt) {

    @Override
    public String toString() {
        return "PortalAnswer[kind=" + kind + "]";
    }
}
