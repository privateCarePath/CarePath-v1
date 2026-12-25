package com.carepath.licence;

import java.util.Optional;

import com.carepath.config.RateLimitConfig;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.DoctorLicenceRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.security.RateLimiter;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.StaffGrants;
import com.carepath.web.dto.MyLicenceResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A doctor's own licence at the bound clinic. Whose it is comes from the session alone (LIC-6). */
@Service
public class MyLicenceService {

    private final DoctorLicenceRepository licences;
    private final AppUserRepository users;
    private final StaffGrants grants;
    private final RateLimiter limiter;

    public MyLicenceService(DoctorLicenceRepository licences, AppUserRepository users, StaffGrants grants,
                            RateLimitConfig rateLimits, CarePathSecurityProperties properties) {
        this.licences = licences;
        this.users = users;
        this.grants = grants;
        CarePathSecurityProperties.RateLimit.Bucket bucket = properties.getRateLimit().getStaffLicence();
        this.limiter = rateLimits.limiter("staff-licence", bucket.getCapacity(), bucket.getWindow(), FailMode.CLOSED);
    }

    @Transactional(readOnly = true)
    public MyLicenceResponse mine() {
        return MyLicenceResponse.of(licences.findLatest(doctor()));
    }

    /**
     * Sends a number for checking, in place of one that still waits (LIC-8). The login's row is locked, so
     * two sends run one after the other, and then the open request, so the operator's decision on it comes
     * wholly before or wholly after.
     */
    @Transactional
    public MyLicenceResponse send(Syndicate syndicate, String number) {
        long userId = doctor();
        if (!limiter.tryConsume("user:" + userId)) {
            throw new DomainException(DomainError.RATE_LIMITED);
        }
        users.lockById(userId).orElseThrow(() -> new DomainException(DomainError.SESSION_REVOKED));
        Optional<DoctorLicence> open = licences.lockOpen(userId);
        if (open.isPresent()) {
            DoctorLicence licence = open.get();
            if (licence.getState() == LicenceState.VERIFIED) {
                throw new DomainException(DomainError.LICENCE_VERIFIED);
            }
            if (licences.isSameLicence(licence.getId(), syndicate.name(), number)) {
                return MyLicenceResponse.of(open);
            }
            licences.replace(licence.getId());
        }
        return MyLicenceResponse.of(Optional.of(licences.saveAndFlush(
                new DoctorLicence(CurrentStaff.clinicId(), userId, syndicate, number))));
    }

    /** The caller's login, while they are an active doctor here: the token's role can be older than that. */
    private long doctor() {
        grants.active(StaffType.DOCTOR).orElseThrow(() -> new DomainException(DomainError.DOCTOR_GRANT_REQUIRED));
        return CurrentStaff.caller().userId();
    }
}
