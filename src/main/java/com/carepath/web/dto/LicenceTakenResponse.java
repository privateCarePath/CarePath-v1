package com.carepath.web.dto;

import java.time.OffsetDateTime;

import com.carepath.service.LicenceTakenException;

/**
 * The 409 body of an onboarding whose licence a live clinic holds: the
 * {@link ErrorResponse} fields plus {@code existing}.
 */
public record LicenceTakenResponse(
        OffsetDateTime timestamp,
        int status,
        String error,
        String message,
        String code,
        LicenceTakenException.Holder existing) {
}
