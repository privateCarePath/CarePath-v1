package com.carepath.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import com.carepath.domain.IdentityVerification;
import com.carepath.domain.Person;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffType;
import com.carepath.domain.VerificationOutcome;
import com.carepath.identity.NationalIdParser;
import com.carepath.identity.ParsedNationalId;
import com.carepath.repository.IdentityVerificationRepository;
import com.carepath.repository.PersonRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.config.RateLimitConfig;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.NationalIdHasher;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies a person's physical national-ID card at a clinic desk, keeping only
 * the outcome (D17).
 *
 * <p>The number typed from the card lives in memory for one call: it is parsed,
 * hashed with the pepper (D9) and dropped. It is never stored, logged, put in an
 * exception or returned. The person keeps the fingerprint, the birth date and the
 * gender; {@code identity_verification} keeps who checked, where, and the outcome.
 *
 * <p>Every attempt spends one token of the staff member's {@code identity-check-staff}
 * bucket first, refused and invalid ones too, so a desk cannot be used to try
 * numbers against the fingerprints. The bucket fails closed: no Redis, no check.
 *
 * <p>Only an ACTIVE receptionist or administrator of the clinic may check a card;
 * only an administrator may revoke. Failed checks (MISMATCH, IN_USE) are recorded
 * by {@link IdentityVerificationRecorder} in their own transaction, so the refusal
 * does not erase them.
 *
 * <p>The caller decides which person may be checked from this clinic: the
 * endpoint that ships with patients (A4) passes only a person with a patient
 * record in the caller's facility.
 */
@Service
public class IdentityVerificationService {

    private static final Set<StaffType> MAY_VERIFY = Set.of(StaffType.RECEPTIONIST, StaffType.ADMIN);

    private final PersonRepository persons;
    private final StaffRoleRepository staffRoles;
    private final IdentityVerificationRepository verifications;
    private final IdentityVerificationRecorder recorder;
    private final NationalIdHasher hasher;
    private final RateLimiter limiter;

    @Autowired
    public IdentityVerificationService(PersonRepository persons, StaffRoleRepository staffRoles,
            IdentityVerificationRepository verifications, IdentityVerificationRecorder recorder,
            NationalIdHasher hasher, RateLimitConfig rateLimits, CarePathSecurityProperties properties) {
        this(persons, staffRoles, verifications, recorder, hasher, limiter(rateLimits, properties));
    }

    IdentityVerificationService(PersonRepository persons, StaffRoleRepository staffRoles,
            IdentityVerificationRepository verifications, IdentityVerificationRecorder recorder,
            NationalIdHasher hasher, RateLimiter limiter) {
        this.persons = persons;
        this.staffRoles = staffRoles;
        this.verifications = verifications;
        this.recorder = recorder;
        this.hasher = hasher;
        this.limiter = limiter;
    }

    private static RateLimiter limiter(RateLimitConfig rateLimits, CarePathSecurityProperties properties) {
        CarePathSecurityProperties.RateLimit.Bucket bucket = properties.getRateLimit().getIdentityCheckStaff();
        return rateLimits.limiter("identity-check-staff", bucket.getCapacity(), bucket.getWindow(), FailMode.CLOSED);
    }

    /**
     * Checks the card typed at the desk against the person.
     *
     * <ul>
     *   <li>No fingerprint yet, and no one else holds this one: the card is attached
     *       to the person and they are verified.</li>
     *   <li>The person's fingerprint is this card's: verified again.</li>
     *   <li>The person's fingerprint is another card's: {@code NATIONAL_ID_MISMATCH},
     *       nothing on the person changes.</li>
     *   <li>Another person holds this card's fingerprint: {@code NATIONAL_ID_IN_USE}.</li>
     * </ul>
     */
    @Transactional
    public VerificationStatus verifyAtClinic(long personId, String nationalId, long facilityId, long staffRoleId) {
        // First, before any lookup: a refused or invalid attempt costs a token too.
        if (!limiter.tryConsume("staff-role:" + staffRoleId)) {
            throw new DomainException(DomainError.IDENTITY_CHECK_RATE_LIMITED);
        }
        requireStaff(staffRoleId, facilityId, MAY_VERIFY);
        Person person = persons.findById(personId)
                .orElseThrow(() -> new DomainException(DomainError.PERSON_NOT_FOUND));
        ParsedNationalId parsed = NationalIdParser.parse(nationalId, LocalDate.now(ZoneOffset.UTC));
        String hash = hasher.hash(parsed.digits());

        if (person.getNationalIdHash() == null) {
            if (persons.findByNationalIdHash(hash).isPresent()) {
                throw failure(personId, VerificationOutcome.IN_USE, facilityId, staffRoleId);
            }
            int attached;
            try {
                attached = persons.attachNationalId(personId, hash, parsed.dateOfBirth(), parsed.gender());
            } catch (DataIntegrityViolationException e) {
                // Another desk attached this card to someone else between the lookup and the update.
                throw failure(personId, VerificationOutcome.IN_USE, facilityId, staffRoleId);
            }
            if (attached == 0) {
                // Another desk attached a card to this same person first: compare with theirs.
                person = persons.findById(personId)
                        .orElseThrow(() -> new DomainException(DomainError.PERSON_NOT_FOUND));
                if (person.getNationalIdHash() == null) {
                    throw new IllegalStateException("Person " + personId + " has no fingerprint after a lost attach");
                }
            }
        }
        if (person.getNationalIdHash() != null && !person.getNationalIdHash().equals(hash)) {
            throw failure(personId, VerificationOutcome.MISMATCH, facilityId, staffRoleId);
        }

        verifications.save(IdentityVerification.atClinic(personId, VerificationOutcome.VERIFIED, facilityId,
                staffRoleId));
        return status(personId);
    }

    /** An administrator undoes a verification; the person is unverified until checked again. */
    @Transactional
    public void revoke(long personId, long facilityId, long staffRoleId) {
        requireStaff(staffRoleId, facilityId, Set.of(StaffType.ADMIN));
        if (!status(personId).verified()) {
            throw new DomainException(DomainError.IDENTITY_NOT_VERIFIED);
        }
        verifications.save(IdentityVerification.atClinic(personId, VerificationOutcome.REVOKED, facilityId,
                staffRoleId));
    }

    /** Verified only while the person's newest row is VERIFIED. */
    @Transactional(readOnly = true)
    public VerificationStatus status(long personId) {
        Optional<IdentityVerification> latest = verifications.findFirstByPersonIdOrderByCreatedAtDescIdDesc(personId);
        return latest
                .filter(row -> row.getOutcome() == VerificationOutcome.VERIFIED)
                .map(row -> new VerificationStatus(true, row.getMethod(), row.getFacilityId(), row.getCreatedAt()))
                .orElseGet(VerificationStatus::notVerified);
    }

    /**
     * When the card matched at this clinic, if its newest check there is that match. Other clinics'
     * checks neither help nor stop it.
     */
    @Transactional(readOnly = true)
    public Optional<OffsetDateTime> matchedAtClinic(long personId, long facilityId) {
        return verifications.findFirstByPersonIdAndFacilityIdOrderByCreatedAtDescIdDesc(personId, facilityId)
                .filter(row -> row.getOutcome() == VerificationOutcome.VERIFIED)
                .map(IdentityVerification::getCreatedAt);
    }

    private void requireStaff(long staffRoleId, long facilityId, Set<StaffType> allowed) {
        boolean allowedHere = staffRoles.findByIdAndClinicId(staffRoleId, facilityId)
                .filter(StaffRole::isActive)
                .filter(role -> allowed.contains(role.type()))
                .isPresent();
        if (!allowedHere) {
            throw new DomainException(DomainError.IDENTITY_CHECK_NOT_ALLOWED);
        }
    }

    private DomainException failure(long personId, VerificationOutcome outcome, long facilityId, long staffRoleId) {
        recorder.recordFailure(personId, outcome, facilityId, staffRoleId);
        return new DomainException(outcome == VerificationOutcome.MISMATCH
                ? DomainError.NATIONAL_ID_MISMATCH
                : DomainError.NATIONAL_ID_IN_USE);
    }
}
