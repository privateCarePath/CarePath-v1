package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * The portal home: the patient's name and sign-in email, their newest identity check, and the
 * clinics whose records they can see now, by name. The name, and the check's date and clinic, are
 * null unless they come from one of those clinics. Never anything about the ID number.
 * {@code recordSharing} is true or left out: whether the patient can share their record (SHR-12).
 */
public record PortalProfileResponse(String fullName, String email, boolean identityVerified,
                                    OffsetDateTime identityVerifiedAt, String identityVerifiedClinic,
                                    List<LinkedClinic> clinics, Boolean recordSharing) {

    public record LinkedClinic(long id, String name) {
    }

    @Override
    public String toString() {
        return "PortalProfileResponse[identityVerified=" + identityVerified + ", clinics=" + clinics.size() + "]";
    }
}
