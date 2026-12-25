package com.carepath.service;

import java.time.OffsetDateTime;

import com.carepath.config.RateLimitConfig;
import com.carepath.domain.AppUser;
import com.carepath.domain.Facility;
import com.carepath.domain.StaffRoleStatus;
import com.carepath.mail.MailSender;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.FacilityRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.security.AuthenticatedUser;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.web.dto.AuthResponse;
import com.carepath.web.dto.MyProfileResponse;
import com.carepath.web.dto.TokenPairResponse;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What a staff member sees and does about their own login at the bound clinic (STP-1, 6, 7 and 8). */
@Service
public class MyAccountService {

    private final AppUserRepository users;
    private final StaffRoleRepository staffRoles;
    private final FacilityRepository facilities;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokens;
    private final InviteService invites;
    private final SessionStates sessionStates;
    private final AuthService auth;
    private final MailSender mail;
    private final RateLimiter limiter;

    @Autowired
    public MyAccountService(AppUserRepository users, StaffRoleRepository staffRoles, FacilityRepository facilities,
                            PasswordEncoder passwordEncoder, RefreshTokenService refreshTokens, InviteService invites,
                            SessionStates sessionStates, AuthService auth, MailSender mail,
                            RateLimitConfig rateLimits, CarePathSecurityProperties properties) {
        this(users, staffRoles, facilities, passwordEncoder, refreshTokens, invites, sessionStates, auth, mail,
                limiter(rateLimits, properties));
    }

    MyAccountService(AppUserRepository users, StaffRoleRepository staffRoles, FacilityRepository facilities,
                     PasswordEncoder passwordEncoder, RefreshTokenService refreshTokens, InviteService invites,
                     SessionStates sessionStates, AuthService auth, MailSender mail, RateLimiter limiter) {
        this.users = users;
        this.staffRoles = staffRoles;
        this.facilities = facilities;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokens = refreshTokens;
        this.invites = invites;
        this.sessionStates = sessionStates;
        this.auth = auth;
        this.mail = mail;
        this.limiter = limiter;
    }

    private static RateLimiter limiter(RateLimitConfig rateLimits, CarePathSecurityProperties properties) {
        CarePathSecurityProperties.RateLimit.Bucket bucket = properties.getRateLimit().getStaffPasswordChange();
        return rateLimits.limiter("staff-password-change", bucket.getCapacity(), bucket.getWindow(), FailMode.CLOSED);
    }

    @Transactional(readOnly = true)
    public MyProfileResponse profile() {
        AuthenticatedUser caller = CurrentStaff.caller();
        long clinicId = CurrentStaff.clinicId();
        AppUser login = users.findById(caller.userId()).orElseThrow(MyAccountService::sessionOver);
        String clinic = facilities.findById(clinicId).map(Facility::getName).orElseThrow(MyAccountService::sessionOver);
        String linkBy = login.getPasswordLinkBy() == null ? null
                : users.findById(login.getPasswordLinkBy()).map(AppUser::getFullName).orElse(null);
        return new MyProfileResponse(login.getFullName(), login.getEmail(), clinic,
                StaffMemberService.views(staffRoles.findByPersonAndClinicAndStatus(login.getPersonId(), clinicId,
                        StaffRoleStatus.ACTIVE.name())),
                login.getPasswordChangedAt(), linkBy, mail.enabled() ? login.isEmailConfirmed() : null);
    }

    /**
     * Sets a new password after checking the current one, ends every other session, closes an open password
     * link, and gives this browser a new session. Two changes at once run one after the other: the login's row
     * is locked, and the second one's session is from before the first change, so it is refused.
     */
    @Transactional
    public IssuedSession<TokenPairResponse> changePassword(String currentPassword, String newPassword) {
        AuthenticatedUser caller = CurrentStaff.caller();
        if (!limiter.tryConsume("user:" + caller.userId())) {
            throw new DomainException(DomainError.RATE_LIMITED);
        }
        AppUser login = users.lockById(caller.userId()).orElseThrow(MyAccountService::sessionOver);
        if (login.getCredentialVersion() != caller.credentialVersion()) {
            throw sessionOver();
        }
        if (login.getPasswordHash() == null || !passwordEncoder.matches(currentPassword, login.getPasswordHash())) {
            throw new DomainException(DomainError.CURRENT_PASSWORD_WRONG);
        }
        login.setPassword(passwordEncoder.encode(newPassword), OffsetDateTime.now(), null);
        login = users.saveAndFlush(login);
        refreshTokens.endAll(login.getId(), "password changed");
        invites.supersede(login.getId());
        sessionStates.evictStaffAfterCommit(login.getId());
        IssuedSession<AuthResponse> session = auth.session(login, DomainError.SESSION_REVOKED);
        return new IssuedSession<>(new TokenPairResponse(session.body().token(), session.body().expiresIn()),
                session.refreshToken());
    }

    private static DomainException sessionOver() {
        return new DomainException(DomainError.SESSION_REVOKED);
    }
}
