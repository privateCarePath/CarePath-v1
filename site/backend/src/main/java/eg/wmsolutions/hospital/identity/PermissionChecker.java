package eg.wmsolutions.hospital.identity;

import eg.wmsolutions.hospital.security.CurrentUser;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/** Used from {@code @PreAuthorize("@perm.can(authentication, 'BEDS', 'VIEW')")}. */
@Component("perm")
public class PermissionChecker {
    private final PermissionService permissions;

    public PermissionChecker(PermissionService permissions) {
        this.permissions = permissions;
    }

    public boolean can(Authentication authentication, String screen, String action) {
        return CurrentUser.from(authentication)
                .map(u -> permissions.can(u.hospitalId(), u.department(), Screen.valueOf(screen), Action.valueOf(action)))
                .orElse(false);
    }
}
