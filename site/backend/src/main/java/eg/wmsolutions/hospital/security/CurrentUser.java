package eg.wmsolutions.hospital.security;

import eg.wmsolutions.hospital.identity.Department;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** The signed-in user as the access token says: user, hospital (tenant) and active department. */
public record CurrentUser(UUID userId, UUID hospitalId, Department department) {
    public static final String CLAIM_TENANT = "tid";
    public static final String CLAIM_DEPT = "dept";

    public static Optional<CurrentUser> from(Authentication auth) {
        if (auth instanceof JwtAuthenticationToken jwt) {
            var t = jwt.getToken();
            return Optional.of(new CurrentUser(
                    UUID.fromString(t.getSubject()),
                    UUID.fromString(t.getClaimAsString(CLAIM_TENANT)),
                    Department.valueOf(t.getClaimAsString(CLAIM_DEPT))));
        }
        return Optional.empty();
    }

    public static Optional<CurrentUser> current() {
        return from(SecurityContextHolder.getContext().getAuthentication());
    }

    public static CurrentUser require() {
        return current().orElseThrow(() -> new IllegalStateException("no authenticated user"));
    }
}
