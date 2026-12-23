package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * The portal home: the patient's name and sign-in email, their newest identity check, and the
 * clinics whose records they can see now, by name. Never anything about the ID number.
 */
public record PortalProfileResponse(String fullName, String email, boolean identityVerified,
                                    OffsetDateTime identityVerifiedAt, String identityVerifiedClinic,
                                    List<LinkedClinic> clinics) {

    public record LinkedClinic(long id, String name) {
    }

    @Override
    public String toString() {
        return "PortalProfileResponse[identityVerified=" + identityVerified + ", clinics=" + clinics.size() + "]";
    }
}
