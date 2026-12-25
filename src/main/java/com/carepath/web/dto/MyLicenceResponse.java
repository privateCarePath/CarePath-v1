package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.carepath.licence.DoctorLicence;
import com.carepath.licence.LicenceStatus;
import com.carepath.licence.Syndicate;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Where the caller's own licence stands. Only {@code status} is there before they send a number. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MyLicenceResponse(LicenceStatus status,
                                Syndicate syndicate,
                                String number,
                                OffsetDateTime sentAt,
                                OffsetDateTime decidedAt,
                                String reason) {

    public static MyLicenceResponse of(Optional<DoctorLicence> latest) {
        LicenceStatus status = LicenceStatus.of(latest);
        return latest.map(l -> new MyLicenceResponse(status, l.getSyndicate(), l.getNumber(), l.getSubmittedAt(),
                        l.getDecidedAt(), l.getReason()))
                .orElseGet(() -> new MyLicenceResponse(status, null, null, null, null, null));
    }

    @Override
    public String toString() {
        return "MyLicenceResponse[status=" + status + ", syndicate=" + syndicate + ", number=[REDACTED]]";
    }
}
