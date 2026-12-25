package com.carepath.licence;

import java.util.Optional;

/** Where a doctor stands, from their latest request. */
public enum LicenceStatus {
    NOT_SENT, PENDING, VERIFIED, REJECTED, WITHDRAWN;

    /** From the newest request that wasn't replaced. */
    public static LicenceStatus of(Optional<DoctorLicence> latest) {
        return latest.map(licence -> valueOf(licence.getState().name())).orElse(NOT_SENT);
    }
}
