package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * One access-log row as an administrator reads it. {@code actorStaffTypes} is the
 * grants the actor held when the row was written: display-only.
 */
public record AccessLogEntry(OffsetDateTime at, String action, String actorName, String actorStaffTypes) {
}
