package com.carepath.service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;

import com.carepath.config.AppProperties;
import com.carepath.domain.AppUser;
import com.carepath.domain.Facility;
import com.carepath.domain.PasswordResetLink;
import com.carepath.domain.StaffType;
import com.carepath.mail.Mail;
import com.carepath.mail.MailNotSentException;
import com.carepath.mail.MailSender;
import com.carepath.mail.StaffMails;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.FacilityRepository;
import com.carepath.repository.PasswordResetLinkRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.Tokens;
import com.carepath.tenant.TenantScope;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A staff member who forgot their password asks for a link, and sets a new one with it (SER-3 to 10).
 *
 * <p>Asking only hands the request over: the lookup and the email happen afterwards on
 * {@code mailExecutor}, so neither the answer nor its time says whether the email is known.
 */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private final AppUserRepository users;
    private final PasswordResetLinkRepository links;
    private final FacilityRepository facilities;
    private final FacilityAdmission admission;
    private final StaffAuthorityService staffAuthority;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokens;
    private final InviteService invites;
    private final LoginAttemptService loginAttempts;
    private final SessionStates sessionStates;
    private final MailSender mail;
    private final AppProperties app;
    private final Duration ttl;
    private final TaskExecutor executor;
    private final TransactionTemplate transaction;

    public PasswordResetService(AppUserRepository users, PasswordResetLinkRepository links,
                                FacilityRepository facilities, FacilityAdmission admission,
                                StaffAuthorityService staffAuthority, PasswordEncoder passwordEncoder,
                                RefreshTokenService refreshTokens, InviteService invites,
                                LoginAttemptService loginAttempts, SessionStates sessionStates, MailSender mail,
                                AppProperties app, CarePathSecurityProperties properties,
                                @Qualifier("mailExecutor") TaskExecutor executor,
                                PlatformTransactionManager transactions) {
        this.users = users;
        this.links = links;
        this.facilities = facilities;
        this.admission = admission;
        this.staffAuthority = staffAuthority;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokens = refreshTokens;
        this.invites = invites;
        this.loginAttempts = loginAttempts;
        this.sessionStates = sessionStates;
        this.mail = mail;
        this.app = app;
        this.ttl = properties.getPasswordResetTtl();
        this.executor = executor;
        this.transaction = new TransactionTemplate(transactions);
    }

    private record Outgoing(long userId, String to, Mail mail) {
    }

    /** Whether the server can send email at all; the same for everyone who asks. */
    public boolean available() {
        return mail.enabled();
    }

    /** Hands the request over and returns. Nothing the caller sees depends on the email (SER-3). */
    public void request(long facilityId, String email) {
        if (!mail.enabled()) {
            return;
        }
        try {
            executor.execute(() -> send(facilityId, email));
        } catch (TaskRejectedException full) {
            log.warn("A password reset request was dropped: the mail queue is full");
        }
    }

    private void send(long facilityId, String email) {
        Optional<Outgoing> outgoing;
        try (var scope = TenantScope.bind(facilityId)) {
            outgoing = transaction.execute(status -> newLink(facilityId, email));
        } catch (RuntimeException failed) {
            // The message may quote the email, so only its type is logged.
            log.error("A password reset request failed: {}", failed.getClass().getName());
            return;
        }
        outgoing.ifPresent(this::deliver);
    }

    /** With no transaction open: a slow provider holds a mail thread, and no database connection. */
    private void deliver(Outgoing outgoing) {
        try {
            mail.send(outgoing.to(), outgoing.mail());
        } catch (MailNotSentException failed) {
            log.warn("The password reset link of user #{} was not sent: {}", outgoing.userId(), failed.getMessage());
        } catch (RuntimeException failed) {
            log.error("The password reset link of user #{} was not sent: {}", outgoing.userId(),
                    failed.getClass().getName());
        }
    }

    /** Empty unless this person could sign in here today and showed that the email is theirs (SER-1, 4). */
    private Optional<Outgoing> newLink(long facilityId, String email) {
        AppUser login = users.findByEmail(PersonIdentityService.normalizeEmail(email)).orElse(null);
        if (login == null || !login.isEmailConfirmed() || !worksHere(login) || !admits(login)) {
            return Optional.empty();
        }
        String clinic = facilities.findById(facilityId).map(Facility::getName).orElseThrow();
        String token = Tokens.newOpaqueToken();
        links.save(new PasswordResetLink(login, Tokens.sha256Hex(token), OffsetDateTime.now().plus(ttl)));
        return Optional.of(new Outgoing(login.getId(), login.getEmail(),
                StaffMails.resetLink(clinic, app.oneTimeLink("/reset-password", token))));
    }

    /**
     * Sets the password with a link, and ends every session of the login. It gives no session: the person
     * signs in with the new password. The login is locked first, as in every change of password, so two uses
     * at once can't both win.
     */
    @Transactional
    public void reset(String rawToken, String newPassword) {
        String hash = Tokens.sha256Hex(rawToken);
        PasswordResetLink link = links.findByTokenHash(hash).orElseThrow(PasswordResetService::invalid);
        long facilityId = link.getFacilityId();
        OffsetDateTime now = OffsetDateTime.now();
        try (var scope = TenantScope.bind(facilityId)) {
            AppUser login = users.lockById(link.getUserId()).orElseThrow(PasswordResetService::invalid);
            if (!worksHere(login) || links.claim(hash, login.getCredentialVersion(), now) != 1) {
                throw invalid();
            }
            login.setPassword(passwordEncoder.encode(newPassword), now, null);
            login = users.saveAndFlush(login);
            refreshTokens.endAll(login.getId(), "password reset by email");
            invites.supersede(login.getId());
            loginAttempts.recordSuccess(loginAttempts.staffKey(facilityId, login.getEmail()));
            sessionStates.evictStaffAfterCommit(login.getId());
        }
    }

    private boolean worksHere(AppUser login) {
        return login.isActive() && !activeTypes(login).isEmpty();
    }

    private boolean admits(AppUser login) {
        try {
            admission.require(login.getFacilityId(), activeTypes(login));
            return true;
        } catch (DomainException closed) {
            return false;
        }
    }

    private Set<StaffType> activeTypes(AppUser login) {
        return staffAuthority.activeStaffTypes(login.getPersonId(), login.getFacilityId());
    }

    private static DomainException invalid() {
        return new DomainException(DomainError.RESET_LINK_INVALID);
    }
}
