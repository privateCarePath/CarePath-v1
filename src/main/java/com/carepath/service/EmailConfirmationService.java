package com.carepath.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;

import com.carepath.config.RateLimitConfig;
import com.carepath.domain.AppUser;
import com.carepath.domain.EmailCode;
import com.carepath.domain.Facility;
import com.carepath.mail.Mail;
import com.carepath.mail.MailNotSentException;
import com.carepath.mail.MailSender;
import com.carepath.mail.StaffMails;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.EmailCodeRepository;
import com.carepath.repository.FacilityRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A staff member shows that the email on their login is theirs (SER-1, 2): a code goes to it, and they type
 * it while signed in. A code and not a link, because a mistyped address belongs to a stranger, who could
 * press a link but can't use a code.
 */
@Service
public class EmailConfirmationService {

    private static final Logger log = LoggerFactory.getLogger(EmailConfirmationService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppUserRepository users;
    private final EmailCodeRepository codes;
    private final FacilityRepository facilities;
    private final PasswordEncoder passwordEncoder;
    private final MailSender mail;
    private final RateLimiter limiter;
    private final Duration ttl;
    private final TransactionTemplate transaction;

    public EmailConfirmationService(AppUserRepository users, EmailCodeRepository codes, FacilityRepository facilities,
                                    PasswordEncoder passwordEncoder, MailSender mail, RateLimitConfig rateLimits,
                                    CarePathSecurityProperties properties, PlatformTransactionManager transactions) {
        this.users = users;
        this.codes = codes;
        this.facilities = facilities;
        this.passwordEncoder = passwordEncoder;
        this.mail = mail;
        CarePathSecurityProperties.RateLimit.Bucket bucket = properties.getRateLimit().getStaffEmailCode();
        this.limiter = rateLimits.limiter("staff-email-code", bucket.getCapacity(), bucket.getWindow(), FailMode.CLOSED);
        this.ttl = properties.getEmailCodeTtl();
        this.transaction = new TransactionTemplate(transactions);
    }

    private record Outgoing(String to, Mail mail) {
    }

    /** Sends a new code, which ends the one before it. The email goes out with no transaction open. */
    public void sendCode() {
        long userId = CurrentStaff.caller().userId();
        if (!mail.enabled()) {
            throw new DomainException(DomainError.EMAIL_NOT_SENT);
        }
        if (!limiter.tryConsume("user:" + userId)) {
            throw new DomainException(DomainError.RATE_LIMITED);
        }
        Optional<Outgoing> outgoing = transaction.execute(status -> newCode(userId));
        if (outgoing.isEmpty()) {
            return;
        }
        try {
            mail.send(outgoing.get().to(), outgoing.get().mail());
        } catch (MailNotSentException ex) {
            log.warn("The email code of user #{} was not sent: {}", userId, ex.getMessage());
            throw new DomainException(DomainError.EMAIL_NOT_SENT);
        }
    }

    /** Empty when the email is confirmed already. */
    private Optional<Outgoing> newCode(long userId) {
        AppUser login = lock(userId);
        if (login.isEmailConfirmed()) {
            return Optional.empty();
        }
        String clinic = facilities.findById(login.getFacilityId()).map(Facility::getName)
                .orElseThrow(EmailConfirmationService::sessionOver);
        String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
        EmailCode row = codes.findById(userId).orElseGet(() -> new EmailCode(userId));
        row.renew(passwordEncoder.encode(code), OffsetDateTime.now().plus(ttl));
        codes.save(row);
        return Optional.of(new Outgoing(login.getEmail(), StaffMails.code(clinic, code)));
    }

    /** Tries at one login run one at a time, and a wrong one counts although the answer is an error. */
    @Transactional(noRollbackFor = DomainException.class)
    public void confirm(String code) {
        AppUser login = lock(CurrentStaff.caller().userId());
        if (login.isEmailConfirmed()) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        EmailCode row = codes.findById(login.getId()).filter(c -> c.isOpen(now))
                .orElseThrow(() -> new DomainException(DomainError.EMAIL_CODE_WRONG));
        if (!passwordEncoder.matches(code, row.getCodeHash())) {
            row.countWrongTry();
            throw new DomainException(DomainError.EMAIL_CODE_WRONG);
        }
        login.confirmEmail(now);
    }

    private AppUser lock(long userId) {
        return users.lockById(userId).orElseThrow(EmailConfirmationService::sessionOver);
    }

    private static DomainException sessionOver() {
        return new DomainException(DomainError.SESSION_REVOKED);
    }
}
