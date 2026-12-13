package com.carepath.service;

import com.carepath.domain.IdentityVerification;
import com.carepath.domain.VerificationOutcome;
import com.carepath.repository.IdentityVerificationRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the row for a failed check in its own transaction, so it survives the
 * refusal that rolls the check itself back (D17). A separate bean so the
 * {@code REQUIRES_NEW} boundary goes through the proxy.
 */
@Component
public class IdentityVerificationRecorder {

    private final IdentityVerificationRepository verifications;

    public IdentityVerificationRecorder(IdentityVerificationRepository verifications) {
        this.verifications = verifications;
    }

    /**
     * @throws IllegalArgumentException for anything but MISMATCH and IN_USE: a
     *         success or a revocation commits with the work it belongs to
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(long personId, VerificationOutcome outcome, long facilityId, long staffRoleId) {
        if (outcome != VerificationOutcome.MISMATCH && outcome != VerificationOutcome.IN_USE) {
            throw new IllegalArgumentException("Only a failed check is recorded on its own: " + outcome);
        }
        verifications.save(IdentityVerification.atClinic(personId, outcome, facilityId, staffRoleId));
    }
}
