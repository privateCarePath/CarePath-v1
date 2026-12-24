package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.audit.PatientActivity;
import com.carepath.domain.StaffType;

/**
 * One time clinic staff opened or changed the patient's record. Never who it was, or the exact action.
 * {@code roles} are the person's jobs then, empty when none was recorded.
 */
public record PortalAccessEntry(OffsetDateTime at, String clinic, List<StaffType> roles, PatientActivity activity) {
}
