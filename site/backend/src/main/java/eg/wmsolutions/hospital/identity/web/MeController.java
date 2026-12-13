package eg.wmsolutions.hospital.identity.web;

import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.identity.Action;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.AuthService;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.HospitalRepository;
import eg.wmsolutions.hospital.identity.PermissionService;
import eg.wmsolutions.hospital.identity.Screen;
import eg.wmsolutions.hospital.security.AuthCookies;
import eg.wmsolutions.hospital.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
public class MeController {
    public record MeResponse(String id, String fullName, String hospitalName, Department department,
                             List<Department> departments, Map<Screen, Set<Action>> permissions) {
    }

    private final AppUserRepository users;
    private final HospitalRepository hospitals;
    private final PermissionService permissions;
    private final AuthService auth;
    private final AuthCookies cookies;

    public MeController(AppUserRepository users, HospitalRepository hospitals, PermissionService permissions, AuthService auth, AuthCookies cookies) {
        this.users = users;
        this.hospitals = hospitals;
        this.permissions = permissions;
        this.auth = auth;
        this.cookies = cookies;
    }

    /** Everything the app shell needs: who, which department, and what this department may do (to build the menu). */
    @GetMapping
    @Transactional(readOnly = true)
    public MeResponse me() {
        CurrentUser u = CurrentUser.require();
        var user = users.findByIdAndHospitalId(u.userId(), u.hospitalId()).orElseThrow(NotFoundException::new);
        var hospital = hospitals.findById(u.hospitalId()).orElseThrow(NotFoundException::new);
        return new MeResponse(user.getId().toString(), user.getFullName(), hospital.getName(), u.department(),
                user.getDepartments().stream().sorted().toList(),
                new TreeMap<>(permissions.grants(u.hospitalId(), u.department())));
    }

    @PostMapping("/department")
    public ResponseEntity<Void> switchDepartment(@Valid @RequestBody AuthDtos.SwitchDepartmentRequest body,
                                                 @CookieValue(name = AuthCookies.REFRESH, required = false) String refresh,
                                                 HttpServletRequest req, HttpServletResponse res) {
        CurrentUser u = CurrentUser.require();
        var result = auth.switchDepartment(u.userId(), u.hospitalId(), body.department(), refresh, req.getRemoteAddr());
        cookies.write(res, result.tokens().accessToken(), result.tokens().refreshToken());
        return ResponseEntity.noContent().build();
    }
}
