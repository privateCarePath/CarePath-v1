package com.carepath.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import com.carepath.domain.StaffType;
import com.carepath.security.AuthenticatedUser;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Unit tests for {@link TenantFilter}: it must bind the tenant from the
 * authenticated JWT principal for the duration of the request and, above all,
 * always release it afterwards — including when the downstream handler throws,
 * since a leaked tenant on a pooled thread is a cross-facility data leak.
 */
class TenantFilterTest {

    private final TenantFilter filter = new TenantFilter();

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void authenticateAs(long userId, long facilityId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, facilityId, 1L, Set.of(StaffType.valueOf(role)), 0);
        var authentication = new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @Test
    void bindsTenantFromAuthenticatedPrincipalThenClearsIt() throws Exception {
        authenticateAs(1L, 7L, "ADMIN");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<Long> tenantSeenInsideChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> tenantSeenInsideChain.set(TenantContext.get());

        filter.doFilter(request, response, chain);

        assertThat(tenantSeenInsideChain.get()).isEqualTo(7L);
        assertThat(TenantContext.get()).isNull();
    }

    @Test
    void clearsTenantEvenWhenTheHandlerThrows() {
        authenticateAs(1L, 7L, "ADMIN");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain explodingChain = (req, res) -> {
            // Confirm the tenant was actually bound before the failure.
            assertThat(TenantContext.get()).isEqualTo(7L);
            throw new ServletException("handler blew up");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, explodingChain))
                .isInstanceOf(ServletException.class);

        // The finally block must have run.
        assertThat(TenantContext.get()).isNull();
    }

    @Test
    void noAuthenticationBindsNoTenant() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(); // no security context
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<Long> tenantSeenInsideChain = new AtomicReference<>(-1L);
        AtomicReference<Boolean> isSetInsideChain = new AtomicReference<>(true);
        FilterChain chain = (req, res) -> {
            tenantSeenInsideChain.set(TenantContext.get());
            isSetInsideChain.set(TenantContext.isSet());
        };

        filter.doFilter(request, response, chain);

        // Public/anonymous request: nothing is bound (never a 400). A scoped
        // repository call in this state fails closed (see TenantFailClosedIT).
        assertThat(tenantSeenInsideChain.get()).isNull();
        assertThat(isSetInsideChain.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(TenantContext.get()).isNull();
    }

    @Test
    void anonymousAuthenticationBindsNoTenant() throws Exception {
        // An AnonymousAuthenticationToken is present but its principal is not an
        // AuthenticatedUser, so no tenant may be derived from it.
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymous", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<Long> tenantSeenInsideChain = new AtomicReference<>(-1L);
        FilterChain chain = (req, res) -> tenantSeenInsideChain.set(TenantContext.get());

        filter.doFilter(request, response, chain);

        assertThat(tenantSeenInsideChain.get()).isNull();
        assertThat(TenantContext.get()).isNull();
    }
}
