package com.carepath.portal;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PatientAccountRepository;
import com.carepath.repository.PatientSetupTokenRepository;
import com.carepath.security.Tokens;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.LoginAttemptService;
import com.carepath.service.PersonIdentityService;
import com.carepath.service.SessionStates;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** What a setup link can do (setup, or signing in to add the clinic), and sign-in (POR-5, POR-5a, POR-6). */
@Service
public class PatientAuthService {

    private final PatientAccountRepository accounts;
    private final PatientAccountLinkRepository links;
    private final PatientSetupTokenRepository setupTokens;
    private final PatientSessionService sessions;
    private final SessionStates sessionStates;
    private final LoginAttemptService loginAttempts;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transaction;
    private final String dummyHash;

    public PatientAuthService(PatientAccountRepository accounts, PatientAccountLinkRepository links,
                              PatientSetupTokenRepository setupTokens, PatientSessionService sessions,
                              SessionStates sessionStates, LoginAttemptService loginAttempts, PasswordEncoder passwordEncoder,
                              PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.links = links;
        this.setupTokens = setupTokens;
        this.sessions = sessions;
        this.sessionStates = sessionStates;
        this.loginAttempts = loginAttempts;
        this.passwordEncoder = passwordEncoder;
        this.transaction = new TransactionTemplate(transactionManager);
        this.dummyHash = passwordEncoder.encode("no-such-patient-" + UUID.randomUUID());
    }

    /**
     * Uses a setup link: sets the email and password, ends every earlier session at once, and leaves the
     * account linked to the clinic that gave the link and to no other. That last part is the
     * security of the whole flow: whoever a doctor hands a link to sees that clinic's visits only,
     * until each other clinic links the account again.
     */
    @Transactional
    public IssuedPatientSession setup(String rawToken, String rawEmail, String password) {
        String hash = Tokens.sha256Hex(rawToken);
        long accountId = setupTokens.findAccountIdByTokenHash(hash).orElseThrow(PatientAuthService::invalidLink);
        accounts.lock(accountId);

        OffsetDateTime now = OffsetDateTime.now();
        PatientSetupToken token = setupTokens.findByTokenHash(hash).filter(t -> t.isOpen(now))
                .orElseThrow(PatientAuthService::invalidLink);
        // Only once the link is known to be good, so a dead one cannot ask who has an account;
        // and before the claim, so the patient can try another email with the same link.
        String email = PersonIdentityService.normalizeEmail(rawEmail);
        if (accounts.findByEmail(email).filter(other -> other.getId() != accountId).isPresent()) {
            throw new DomainException(DomainError.PORTAL_EMAIL_TAKEN);
        }
        if (setupTokens.claim(token.getId(), now) != 1) {
            throw invalidLink();
        }

        PatientAccount account = accounts.findById(accountId).orElseThrow(PatientAuthService::invalidLink);
        account.completeSetup(email, passwordEncoder.encode(password), now);
        try {
            accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException e) {
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("ux_patient_account_email")) {
                // Another account took the email since the check. The claim rolls back with this.
                throw new DomainException(DomainError.PORTAL_EMAIL_TAKEN);
            }
            throw e;
        }

        sessions.revokeAll(accountId, "password set from a setup link");
        sessionStates.evictPatientAfterCommit(accountId);
        links.unlinkAllExcept(accountId, token.getPatientId(), "new setup link from another clinic", now);
        linkIssuingClinic(token);
        // The setup link is this realm's forgot-password: the failed tries that led to it are over.
        loginAttempts.recordSuccess(loginAttempts.patientKey(email));
        return sessions.issue(account, now);
    }

    /**
     * Signs in to the account a setup link was given for, and adds that link's clinic to it. Only
     * the account's own email and password will do, so an account someone else set up in the
     * patient's name gains nothing. Unlike setup, it disconnects no clinic and ends no session.
     */
    public IssuedPatientSession addClinic(String rawToken, String rawEmail, String password) {
        PatientSetupToken token = setupTokens.findByTokenHash(Tokens.sha256Hex(rawToken))
                .filter(t -> t.isOpen(OffsetDateTime.now()))
                .orElseThrow(PatientAuthService::invalidLink);
        String email = PersonIdentityService.normalizeEmail(rawEmail);
        PatientAccount account = checkPassword(email, password, accounts.findById(token.getPatientAccountId())
                .filter(own -> own.isActive() && own.getEmail().equals(email)));
        return transaction.execute(status -> {
            accounts.lock(account.getId());
            if (setupTokens.claim(token.getId(), OffsetDateTime.now()) != 1) {
                throw invalidLink();
            }
            linkIssuingClinic(token);
            return sessions.open(account.getId(), account.getPasswordHash());
        });
    }

    /**
     * Lockout first, then one BCrypt whatever the account's state, then one uniform 401: an
     * unknown email, a wrong password and an account not set up yet look the same (POR-6).
     */
    public IssuedPatientSession login(String rawEmail, String password) {
        String email = PersonIdentityService.normalizeEmail(rawEmail);
        PatientAccount account = checkPassword(email, password,
                accounts.findByEmail(email).filter(PatientAccount::isActive));
        return sessions.open(account.getId(), account.getPasswordHash());
    }

    private PatientAccount checkPassword(String email, String password, Optional<PatientAccount> found) {
        String lockoutKey = loginAttempts.patientKey(email);
        loginAttempts.assertNotLocked(lockoutKey);
        PatientAccount account = found.orElse(null);
        boolean matches = passwordEncoder.matches(password, account == null ? dummyHash : account.getPasswordHash());
        if (account == null || !matches) {
            loginAttempts.recordFailure(lockoutKey);
            throw new DomainException(DomainError.INVALID_CREDENTIALS);
        }
        loginAttempts.recordSuccess(lockoutKey);
        return account;
    }

    /** The caller holds the account's lock. */
    private void linkIssuingClinic(PatientSetupToken token) {
        if (links.findByPatientIdAndUnlinkedAtIsNull(token.getPatientId()).isEmpty()) {
            links.save(new PatientAccountLink(token.getPatientAccountId(), token.getPatientId(),
                    token.getFacilityId(), token.getCreatedByStaffRoleId()));
        }
    }

    private static DomainException invalidLink() {
        return new DomainException(DomainError.PORTAL_SETUP_INVALID);
    }
}
