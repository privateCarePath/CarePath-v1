package eg.wmsolutions.hospital.identity;

import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.Tokens;
import eg.wmsolutions.hospital.security.SecurityProperties;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    public record LoginResult(AppUser user, Department department, TokenService.Issued tokens) {
    }

    // Spends the same BCrypt time when the user does not exist, so response time does not reveal usernames.
    private final String dummyHash;

    private final AppUserRepository users;
    private final PasswordSetupTokenRepository setupTokens;
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final AuditService audit;
    private final SecurityProperties props;

    public AuthService(AppUserRepository users, PasswordSetupTokenRepository setupTokens, PasswordEncoder encoder,
                       TokenService tokens, AuditService audit, SecurityProperties props) {
        this.users = users;
        this.setupTokens = setupTokens;
        this.encoder = encoder;
        this.tokens = tokens;
        this.audit = audit;
        this.props = props;
        this.dummyHash = encoder.encode(Tokens.random());
    }

    @Transactional(noRollbackFor = InvalidCredentialsException.class)
    public LoginResult login(String username, String password, Department requested, String ip) {
        Instant now = Instant.now();
        AppUser user = users.findByUsername(username.trim().toLowerCase()).orElse(null);
        if (user == null) {
            encoder.matches(password, dummyHash);
            audit.record(null, null, "LOGIN_FAILED", "user", null, ip);
            throw new InvalidCredentialsException();
        }
        boolean ok = user.getPasswordHash() != null && encoder.matches(password, user.getPasswordHash());
        if (!ok || user.isLocked(now) || user.getStatus() != UserStatus.ACTIVE) {
            if (!ok) {
                user.recordFailedLogin(now, props.maxFailedLogins(), props.lockDuration());
            }
            audit.record(user.getHospitalId(), user.getId(), "LOGIN_FAILED", "user", user.getId().toString(), ip);
            throw new InvalidCredentialsException();
        }
        Department dept = pickDepartment(user, requested);
        user.recordLogin(now);
        audit.record(user.getHospitalId(), user.getId(), "LOGIN", "department", dept.name(), ip);
        return new LoginResult(user, dept, tokens.issue(user, dept, UUID.randomUUID()));
    }

    /** Switching department ends the current sign-in and starts a new one scoped to the new department. */
    @Transactional
    public LoginResult switchDepartment(UUID userId, UUID hospitalId, Department target, String currentRefresh, String ip) {
        AppUser user = users.findByIdAndHospitalId(userId, hospitalId).orElseThrow(InvalidCredentialsException::new);
        if (!user.getDepartments().contains(target) || user.getStatus() != UserStatus.ACTIVE) {
            throw new org.springframework.security.access.AccessDeniedException("not a member of " + target);
        }
        if (currentRefresh != null) {
            tokens.revoke(currentRefresh);
        }
        audit.record(hospitalId, userId, "DEPARTMENT_SWITCH", "department", target.name(), ip);
        return new LoginResult(user, target, tokens.issue(user, target, UUID.randomUUID()));
    }

    @Transactional
    public String createSetupToken(AppUser user) {
        String raw = Tokens.random();
        setupTokens.save(new PasswordSetupToken(user.getId(), Tokens.sha256(raw), Instant.now().plus(props.passwordSetupTtl())));
        return raw;
    }

    @Transactional(noRollbackFor = InvalidCredentialsException.class)
    public void setPassword(String rawToken, String newPassword, String ip) {
        Instant now = Instant.now();
        PasswordSetupToken token = setupTokens.findByTokenHash(Tokens.sha256(rawToken))
                .filter(t -> t.isUsable(now))
                .orElseThrow(InvalidCredentialsException::new);
        AppUser user = users.findById(token.getUserId()).orElseThrow(InvalidCredentialsException::new);
        user.setPasswordHash(encoder.encode(newPassword));
        user.unlock();
        token.markUsed(now);
        audit.record(user.getHospitalId(), user.getId(), "PASSWORD_SET", "user", user.getId().toString(), ip);
    }

    private static Department pickDepartment(AppUser user, Department requested) {
        if (requested != null && user.getDepartments().contains(requested)) {
            return requested;
        }
        // Stable default when none was asked for: the first in enum order.
        return user.getDepartments().stream().sorted().findFirst().orElseThrow(InvalidCredentialsException::new);
    }
}
