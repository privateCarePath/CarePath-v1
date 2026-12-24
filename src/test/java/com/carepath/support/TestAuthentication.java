package com.carepath.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import java.util.Set;

import com.carepath.domain.StaffType;
import com.carepath.security.AuthenticatedUser;
import com.carepath.security.PlatformAdminPrincipal;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Test-only authentication. A1 has no JWT: every endpoint test installs the
 * principal A2's JWT filters will build, with exactly the authorities those
 * filters will grant. A2 replaces the mechanism, not the tests.
 */
public final class TestAuthentication {

    private TestAuthentication() {
    }

    /** A staff member of {@code facilityId} holding one ACTIVE grant per given type. */
    public static RequestPostProcessor staff(long userId, long personId, long facilityId, StaffType... types) {
        return authentication(staffAuthentication(userId, personId, facilityId, types));
    }

    public static Authentication staffAuthentication(long userId, long personId, long facilityId, StaffType... types) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, facilityId, personId, Set.of(types), 0);
        return new UsernamePasswordAuthenticationToken(principal, null,
                principal.authorities().stream().map(SimpleGrantedAuthority::new).toList());
    }

    /** The platform operator. */
    public static RequestPostProcessor platformAdmin(long platformAdminId) {
        PlatformAdminPrincipal principal = new PlatformAdminPrincipal(platformAdminId);
        return authentication(new UsernamePasswordAuthenticationToken(principal, null,
                principal.authorities().stream().map(SimpleGrantedAuthority::new).toList()));
    }
}
