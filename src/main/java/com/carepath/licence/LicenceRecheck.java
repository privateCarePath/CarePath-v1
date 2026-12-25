package com.carepath.licence;

import com.carepath.repository.AppUserRepository;
import com.carepath.repository.DoctorLicenceRepository;

import org.springframework.stereotype.Component;

/**
 * Sends a doctor's licence for checking again when their specialty changes (LIC-5): the operator ticked that
 * the old one fits, and every visit shows it.
 */
@Component
public class LicenceRecheck {

    private final DoctorLicenceRepository licences;
    private final AppUserRepository users;

    public LicenceRecheck(DoctorLicenceRepository licences, AppUserRepository users) {
        this.licences = licences;
        this.users = users;
    }

    /**
     * The same number, as a new request in place of the waiting or verified one. New, so an operator who still
     * has the old one open can't verify a specialty they didn't see. Locks as {@link MyLicenceService#send}
     * does, inside the caller's transaction.
     */
    public void specialtyChanged(long appUserId) {
        users.lockById(appUserId);
        licences.lockOpen(appUserId).ifPresent(open -> {
            licences.replaceOpen(open.getId());
            licences.saveAndFlush(new DoctorLicence(open.getClinicId(), appUserId, open.getSyndicate(), open.getNumber()));
        });
    }
}
