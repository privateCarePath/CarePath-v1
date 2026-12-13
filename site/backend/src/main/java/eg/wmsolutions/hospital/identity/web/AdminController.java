package eg.wmsolutions.hospital.identity.web;

import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.PageResponse;
import eg.wmsolutions.hospital.identity.Action;
import eg.wmsolutions.hospital.identity.AppUser;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.AuthService;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.PermissionService;
import eg.wmsolutions.hospital.identity.Screen;
import eg.wmsolutions.hospital.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Users and permissions screen. Every query is scoped to the admin's own hospital; other hospitals' ids return 404. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
    public record UserRow(String id, String username, String fullName, List<Department> departments, String status,
                          boolean locked, Instant lastLoginAt) {
        static UserRow of(AppUser u) {
            return new UserRow(u.getId().toString(), u.getUsername(), u.getFullName(), u.getDepartments().stream().sorted().toList(),
                    u.getStatus().name(), u.isLocked(Instant.now()), u.getLastLoginAt());
        }
    }

    public record CreateUserRequest(
            @NotBlank @Size(max = 64) @Pattern(regexp = "^[a-z0-9._-]{3,64}$") String username,
            @NotBlank @Size(max = 200) String fullName,
            @NotEmpty Set<Department> departments) {
    }

    /** The set-up link is shown once to the admin to hand over; it is single-use and expires (default 30 minutes). */
    public record CreateUserResponse(UserRow user, String setupToken) {
    }

    private final AppUserRepository users;
    private final AuthService auth;
    private final PermissionService permissions;
    private final AuditService audit;

    public AdminController(AppUserRepository users, AuthService auth, PermissionService permissions, AuditService audit) {
        this.users = users;
        this.auth = auth;
        this.permissions = permissions;
        this.audit = audit;
    }

    @GetMapping("/users")
    @PreAuthorize("@perm.can(authentication, 'USERS', 'VIEW')")
    @Transactional(readOnly = true)
    public PageResponse<UserRow> list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        CurrentUser u = CurrentUser.require();
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by("fullName"));
        return PageResponse.of(users.findByHospitalId(u.hospitalId(), pageable), UserRow::of);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'USERS', 'EDIT')")
    @Transactional
    public CreateUserResponse create(@Valid @RequestBody CreateUserRequest body, HttpServletRequest req) {
        CurrentUser u = CurrentUser.require();
        if (users.existsByUsername(body.username())) {
            throw new ConflictException("USERNAME_TAKEN", "اسم المستخدم ده مستخدم قبل كده.");
        }
        AppUser created = users.save(new AppUser(u.hospitalId(), body.username(), body.fullName().trim(), EnumSet.copyOf(body.departments())));
        String token = auth.createSetupToken(created);
        audit.record(u.hospitalId(), u.userId(), "USER_CREATED", "user", created.getId().toString(), req.getRemoteAddr());
        return new CreateUserResponse(UserRow.of(created), token);
    }

    /** A new single-use link for a forgotten password; the current password keeps working until the link is used. */
    @PostMapping("/users/{id}/setup-link")
    @PreAuthorize("@perm.can(authentication, 'USERS', 'APPROVE')")
    @Transactional
    public CreateUserResponse newSetupLink(@PathVariable UUID id, HttpServletRequest req) {
        CurrentUser u = CurrentUser.require();
        AppUser user = users.findByIdAndHospitalId(id, u.hospitalId()).orElseThrow(NotFoundException::new);
        String token = auth.createSetupToken(user);
        audit.record(u.hospitalId(), u.userId(), "SETUP_LINK_ISSUED", "user", id.toString(), req.getRemoteAddr());
        return new CreateUserResponse(UserRow.of(user), token);
    }

    @PostMapping("/users/{id}/unlock")
    @PreAuthorize("@perm.can(authentication, 'USERS', 'APPROVE')")
    @Transactional
    public UserRow unlock(@PathVariable UUID id, HttpServletRequest req) {
        CurrentUser u = CurrentUser.require();
        AppUser user = users.findByIdAndHospitalId(id, u.hospitalId()).orElseThrow(NotFoundException::new);
        user.unlock();
        audit.record(u.hospitalId(), u.userId(), "USER_UNLOCKED", "user", id.toString(), req.getRemoteAddr());
        return UserRow.of(user);
    }

    @GetMapping("/departments/{department}/permissions")
    @PreAuthorize("@perm.can(authentication, 'USERS', 'VIEW')")
    public Map<Screen, Set<Action>> permissions(@PathVariable Department department) {
        return permissions.grants(CurrentUser.require().hospitalId(), department);
    }

    @PutMapping("/departments/{department}/permissions")
    @PreAuthorize("@perm.can(authentication, 'USERS', 'EDIT')")
    public Map<Screen, Set<Action>> replacePermissions(@PathVariable Department department,
                                                       @RequestBody Map<Screen, Set<Action>> grants, HttpServletRequest req) {
        CurrentUser u = CurrentUser.require();
        permissions.replace(u.hospitalId(), department, grants);
        audit.record(u.hospitalId(), u.userId(), "PERMISSIONS_CHANGED", "department", department.name(), req.getRemoteAddr());
        return permissions.grants(u.hospitalId(), department);
    }
}
