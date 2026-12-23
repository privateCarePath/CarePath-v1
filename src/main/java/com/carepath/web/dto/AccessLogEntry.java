package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * One access-log row as an administrator reads it. {@code actorType} is {@code STAFF}, or
 * {@code PATIENT} when the patient read their own file in the portal; a patient's row names
 * nobody. {@code actorStaffTypes} is the
 * grants the actor held when the row was written: display-only.
 */
public record AccessLogEntry(OffsetDateTime at, String actorType, String action, String actorName,
                             String actorStaffTypes) {
}
