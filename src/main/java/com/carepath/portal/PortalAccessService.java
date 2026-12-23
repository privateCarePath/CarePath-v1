package com.carepath.portal;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.carepath.audit.AuditAction;
import com.carepath.audit.AuditPatientAccess;
import com.carepath.config.AppProperties;
import com.carepath.domain.Facility;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffType;
import com.carepath.patient.Patient;
import com.carepath.repository.FacilityRepository;
import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PatientAccountRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.repository.PatientSetupTokenRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.security.AuthenticatedUser;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.Tokens;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.IdentityVerificationService;
import com.carepath.service.VerificationStatus;
import com.carepath.web.dto.PortalAccessResponse;
import com.carepath.web.dto.SetupLinkResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The clinic's side of the patient portal (POR-2 to POR-4): the desk checks the card, then a
 * doctor gives the patient a one-time link. The portal shows visits, which only doctors may read,
 * so nobody else at the clinic ever holds the link.
 *
 * <p>The card check is a number typed by staff, so it proves less than it seems. A setup link
 * therefore links nothing by itself: the patient adds the clinic by signing in from it, or by
 * finishing setup, which closes every other clinic (see {@link PatientAuthService}).
 */
@Service
public class PortalAccessService {

    /** Long enough for a visit later the same day, short enough that the desk saw this patient. */
    private static final Duration CARD_CHECK_GOOD_FOR = Duration.ofHours(24);

    private final PatientRepository patients;
    private final PatientAccountRepository accounts;
    private final PatientAccountLinkRepository links;
    private final PatientSetupTokenRepository setupTokens;
    private final StaffRoleRepository grants;
    private final FacilityRepository facilities;
    private final IdentityVerificationService identity;
    private final CarePathSecurityProperties security;
    private final AppProperties app;

    public PortalAccessService(PatientRepository patients, PatientAccountRepository accounts,
                               PatientAccountLinkRepository links, PatientSetupTokenRepository setupTokens,
                               StaffRoleRepository grants, FacilityRepository facilities,
                               IdentityVerificationService identity, CarePathSecurityProperties security,
                               AppProperties app) {
        this.patients = patients;
        this.accounts = accounts;
        this.links = links;
        this.setupTokens = setupTokens;
        this.grants = grants;
        this.facilities = facilities;
        this.identity = identity;
        this.security = security;
        this.app = app;
    }

    /** The identity badge and this clinic's own access state; nothing about other clinics' access. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional(readOnly = true)
    public PortalAccessResponse status(long patientId) {
        return view(requirePatient(patientId));
    }

    private PortalAccessResponse view(Patient patient) {
        long patientId = patient.getId();
        if (patient.isWithoutId()) {
            // No person to have checked, and no access before there is one (EMG-6).
            return new PortalAccessResponse(false, null, null, "NONE", null, null);
        }
        VerificationStatus verified = identity.status(patient.getPersonId());
        // Where else a person is treated can itself be health information: another clinic's check
        // shows as "verified", without its name or date.
        boolean checkedHere = Objects.equals(verified.facilityId(), CurrentStaff.clinicId());
        String clinic = checkedHere
                ? facilities.findById(verified.facilityId()).map(Facility::getName).orElse(null) : null;
        OffsetDateTime linkExpiry = setupTokens.findByPatientIdAndUsedAtIsNullAndSupersededAtIsNull(patientId)
                .map(PatientSetupToken::getExpiresAt).orElse(null);
        String access = links.findByPatientIdAndUnlinkedAtIsNull(patientId).isPresent() ? "LINKED"
                : linkExpiry != null ? "SETUP_LINK_GIVEN" : "NONE";
        return new PortalAccessResponse(verified.verified(), checkedHere ? verified.at() : null, clinic, access, linkExpiry,
                cardCheckedUntil(patient.getPersonId(), CurrentStaff.clinicId()).orElse(null));
    }

    /**
     * The desk's step: the number on the card. Reception may not read visits, so it never sees a link,
     * only whether the card matched. A failed check leaves only its own verification row.
     */
    @PreAuthorize("hasAnyRole('RECEPTIONIST','ADMIN')")
    @Transactional
    public PortalAccessResponse checkCard(long patientId, String nationalId) {
        Patient patient = requireNationalIdPatient(patientId);
        long clinicId = CurrentStaff.clinicId();
        long staffRoleId = activeGrant(clinicId, StaffType.RECEPTIONIST, StaffType.ADMIN)
                .orElseThrow(() -> new DomainException(DomainError.IDENTITY_CHECK_NOT_ALLOWED));
        identity.verifyAtClinic(patient.getPersonId(), nationalId, clinicId, staffRoleId);
        return view(patient);
    }

    /**
     * The doctor's step: a one-time link, while this clinic's card check is good. The doctor can't
     * link an account, and isn't told that one exists: only whoever signs in to it from the link adds
     * this clinic, so an account someone else set up in the patient's name never reaches this clinic's
     * file. Issuing holds the account's lock, so two clinics take turns.
     */
    @PreAuthorize("hasRole('DOCTOR')")
    @Transactional
    @AuditPatientAccess(action = AuditAction.LINK_PATIENT_ACCOUNT, patient = "#patientId")
    public SetupLinkResponse giveLink(long patientId) {
        Patient patient = requireNationalIdPatient(patientId);
        long clinicId = CurrentStaff.clinicId();
        long personId = patient.getPersonId();
        long staffRoleId = activeGrant(clinicId, StaffType.DOCTOR)
                .orElseThrow(() -> new DomainException(DomainError.DOCTOR_GRANT_REQUIRED));
        if (cardCheckedUntil(personId, clinicId).isEmpty()) {
            throw new DomainException(DomainError.PORTAL_CARD_CHECK_NEEDED);
        }
        accounts.insertIfAbsent(personId);
        long accountId = accounts.findIdByPersonId(personId).orElseThrow();
        accounts.lock(accountId);
        return issueSetupLink(accountId, patientId, clinicId, staffRoleId);
    }

    private Optional<OffsetDateTime> cardCheckedUntil(long personId, long clinicId) {
        return identity.matchedAtClinic(personId, clinicId)
                .map(at -> at.plus(CARD_CHECK_GOOD_FOR))
                .filter(until -> until.isAfter(OffsetDateTime.now()));
    }

    /**
     * Ends this clinic's access: its link, and a setup link it gave that is still open. The
     * account, and what it sees of other clinics, stay as they are.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    @AuditPatientAccess(action = AuditAction.UNLINK_PATIENT_ACCOUNT, patient = "#patientId")
    public PortalAccessResponse remove(long patientId, String reason) {
        Patient patient = requirePatient(patientId);
        long staffRoleId = activeGrant(CurrentStaff.clinicId(), StaffType.ADMIN)
                .orElseThrow(() -> new AccessDeniedException("Not an active administrator at this clinic"));
        long accountId = accounts.findIdByPersonId(patient.getPersonId())
                .orElseThrow(() -> new DomainException(DomainError.PORTAL_NOT_LINKED));
        accounts.lock(accountId);
        OffsetDateTime now = OffsetDateTime.now();
        int ended = links.unlinkPatient(patientId, staffRoleId, reason.trim(), now)
                + setupTokens.supersedeOpenForPatient(patientId, now);
        if (ended == 0) {
            throw new DomainException(DomainError.PORTAL_NOT_LINKED);
        }
        return view(patient);
    }

    private SetupLinkResponse issueSetupLink(long accountId, long patientId, long clinicId, long staffRoleId) {
        OffsetDateTime now = OffsetDateTime.now();
        setupTokens.supersedeOpen(accountId, now);
        String raw = Tokens.newOpaqueToken();
        OffsetDateTime expiresAt = now.plus(security.getInviteTtl());
        setupTokens.save(new PatientSetupToken(accountId, patientId, clinicId, staffRoleId, Tokens.sha256Hex(raw),
                expiresAt));
        String base = app.getBaseUrl();
        String root = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        return new SetupLinkResponse(root + "/portal/setup#token=" + raw, expiresAt);
    }

    // ------------------------------------------------------------------

    /** 404 for another clinic's patient: the tenant filter hides the row. */
    private Patient requirePatient(long patientId) {
        CurrentStaff.clinicId();
        return patients.findById(patientId).orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
    }

    /** A card check would attach a national ID to a passport patient's person. */
    private Patient requireNationalIdPatient(long patientId) {
        Patient patient = requirePatient(patientId);
        if (!"NATIONAL_ID".equals(patient.getIdentifierType())) {
            throw new DomainException(DomainError.PORTAL_NEEDS_NATIONAL_ID);
        }
        return patient;
    }

    /** The caller's own grant of one of these types, still ACTIVE at this clinic (the token alone is not enough). */
    private Optional<Long> activeGrant(long clinicId, StaffType... types) {
        AuthenticatedUser caller = CurrentStaff.caller();
        return grants.findByPersonAndClinicAndStatus(caller.personId(), clinicId, "ACTIVE").stream()
                .filter(r -> List.of(types).contains(r.type()) && Objects.equals(r.getAppUserId(), caller.userId()))
                .map(StaffRole::getId)
                .findFirst();
    }
}
