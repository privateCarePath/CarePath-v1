package com.carepath.licence;

import com.carepath.repository.DoctorLicenceRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;

import org.springframework.stereotype.Component;

/**
 * What only a doctor may change needs a verified syndicate licence (LIC-1). It is read from the database on
 * every call, never from the token, so a verification and its withdrawal both work on the next request.
 * Callers check the doctor's role at the clinic first: someone whose role ended is told that instead.
 */
@Component
public class DoctorGate {

    private final DoctorLicenceRepository licences;

    public DoctorGate(DoctorLicenceRepository licences) {
        this.licences = licences;
    }

    public boolean isVerified(long appUserId) {
        return licences.isVerified(appUserId);
    }

    public void requireVerified(long appUserId) {
        if (!isVerified(appUserId)) {
            throw new DomainException(DomainError.DOCTOR_NOT_VERIFIED);
        }
    }

    /** The decision that verified the doctor, for what has to end with that very decision (SHR-10). */
    public long verifiedLicence(long appUserId) {
        return licences.findVerifiedId(appUserId)
                .orElseThrow(() -> new DomainException(DomainError.DOCTOR_NOT_VERIFIED));
    }
}
