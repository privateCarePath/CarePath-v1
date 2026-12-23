package com.carepath.portal;

import java.time.OffsetDateTime;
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
import com.carepath.web.dto.GivePortalAccessResponse;
import com.carepath.web.dto.PortalAccessResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The clinic desk's side of the patient portal (POR-2 to POR-4): check the card, then link the
 * account the patient confirms or give a one-time setup link.
 *
 * <p>The card check is a number typed by staff, so it proves less than it seems. A setup link
 * therefore links nothing by itself: finishing setup opens the clinic that gave it and closes
 * every other (see {@link PatientAuthService}).
 */
@Service
public class PortalAccessService {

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
        Patient patient = requirePatient(patientId);
        VerificationStatus verified = identity.status(patient.getPersonId());
        String clinic = verified.facilityId() == null ? null
                : facilities.findById(verified.facilityId()).map(Facility::getName).orElse(null);
        OffsetDateTime linkExpiry = setupTokens.findByPatientIdAndUsedAtIsNullAndSupersededAtIsNull(patientId)
                .map(PatientSetupToken::getExpiresAt).orElse(null);
        String access = links.findByPatientIdAndUnlinkedAtIsNull(patientId).isPresent() ? "LINKED"
                : linkExpiry != null ? "SETUP_LINK_GIVEN" : "NONE";
        return new PortalAccessResponse(verified.verified(), verified.at(), clinic, access, linkExpiry);
    }

    /**
     * Checks the card, then gives access. A failed check leaves only its own verification row.
     * Everything after it holds the account's lock, so two desks take turns.
     */
    @PreAuthorize("hasAnyRole('RECEPTIONIST','ADMIN')")
    @Transactional
    @AuditPatientAccess(action = AuditAction.LINK_PATIENT_ACCOUNT,
            patient = "#result.outcome() == 'CONFIRM_ACCOUNT' ? null : #patientId")
    public GivePortalAccessResponse give(long patientId, String nationalId, AccountChoice choice) {
        Patient patient = requirePatient(patientId);
        if (!"NATIONAL_ID".equals(patient.getIdentifierType())) {
            throw new DomainException(DomainError.PORTAL_NEEDS_NATIONAL_ID);
        }
        long clinicId = CurrentStaff.clinicId();
        long personId = patient.getPersonId();
        long staffRoleId = deskGrant(clinicId);
        identity.verifyAtClinic(personId, nationalId, clinicId, staffRoleId);

        accounts.insertIfAbsent(personId);
        long accountId = accounts.findIdByPersonId(personId).orElseThrow();
        accounts.lock(accountId);
        PatientAccount account = accounts.findById(accountId).orElseThrow();

        Optional<PatientAccountLink> linkedHere = links.findByPatientIdAndUnlinkedAtIsNull(patientId);
        if (account.isActive() && linkedHere.isEmpty() && choice != AccountChoice.NEW_SETUP_LINK) {
            if (choice == null) {
                return GivePortalAccessResponse.confirm(mask(account.getEmail()));
            }
            links.save(new PatientAccountLink(accountId, patientId, clinicId, staffRoleId));
            return GivePortalAccessResponse.linked();
        }
        return issueSetupLink(accountId, patientId, clinicId, staffRoleId);
    }

    private GivePortalAccessResponse issueSetupLink(long accountId, long patientId, long clinicId, long staffRoleId) {
        OffsetDateTime now = OffsetDateTime.now();
        setupTokens.supersedeOpen(accountId, now);
        String raw = Tokens.newOpaqueToken();
        OffsetDateTime expiresAt = now.plus(security.getInviteTtl());
        setupTokens.save(new PatientSetupToken(accountId, patientId, clinicId, staffRoleId, Tokens.sha256Hex(raw),
                expiresAt));
        String base = app.getBaseUrl();
        String root = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        return GivePortalAccessResponse.link(root + "/portal/setup#token=" + raw, expiresAt);
    }

    // ------------------------------------------------------------------

    /** 404 for another clinic's patient: the tenant filter hides the row. */
    private Patient requirePatient(long patientId) {
        CurrentStaff.clinicId();
        return patients.findById(patientId).orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
    }

    /** The caller's own grant that may check a card, still ACTIVE at this clinic. */
    private long deskGrant(long clinicId) {
        AuthenticatedUser caller = CurrentStaff.caller();
        return grants.findByPersonAndClinicAndStatus(caller.personId(), clinicId, "ACTIVE").stream()
                .filter(r -> r.type() == StaffType.RECEPTIONIST || r.type() == StaffType.ADMIN)
                .filter(r -> Objects.equals(r.getAppUserId(), caller.userId()))
                .map(StaffRole::getId)
                .findFirst()
                .orElseThrow(() -> new DomainException(DomainError.IDENTITY_CHECK_NOT_ALLOWED));
    }

    /** {@code mona@gmail.com} becomes {@code m•••@gmail.com}. */
    static String mask(String email) {
        return email.substring(0, 1) + "•••" + email.substring(email.lastIndexOf('@'));
    }
}
