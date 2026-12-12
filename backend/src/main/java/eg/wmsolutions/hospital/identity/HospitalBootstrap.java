package eg.wmsolutions.hospital.identity;

import eg.wmsolutions.hospital.audit.AuditService;
import java.util.EnumSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** First run of a production install: the hospital and its first admin, who sets a password through a one-time link. */
@Service
public class HospitalBootstrap {
    public record Result(UUID hospitalId, UUID adminId, String setupToken) {
    }

    private final HospitalService hospitals;
    private final AppUserRepository users;
    private final AuthService auth;
    private final AuditService audit;

    public HospitalBootstrap(HospitalService hospitals, AppUserRepository users, AuthService auth, AuditService audit) {
        this.hospitals = hospitals;
        this.users = users;
        this.auth = auth;
        this.audit = audit;
    }

    @Transactional
    public Result create(String hospitalName, String adminUsername) {
        String name = hospitalName == null ? "" : hospitalName.strip();
        if (name.isEmpty() || name.length() > 200) {
            throw new IllegalArgumentException("hospital name must be 1 to 200 characters");
        }
        if (adminUsername == null || !adminUsername.matches("^[a-z0-9._-]{3,64}$")) {
            throw new IllegalArgumentException("admin username: 3 to 64 of a-z 0-9 . _ -");
        }
        if (users.existsByUsername(adminUsername)) {
            throw new IllegalStateException("username '" + adminUsername + "' already exists: nothing was created");
        }
        UUID h = hospitals.create(name).getId();
        AppUser admin = users.save(new AppUser(h, adminUsername, "مدير النظام", EnumSet.of(Department.ADMIN)));
        String token = auth.createSetupToken(admin);
        audit.record(h, admin.getId(), "HOSPITAL_BOOTSTRAPPED", "hospital", h.toString(), "local");
        return new Result(h, admin.getId(), token);
    }
}
