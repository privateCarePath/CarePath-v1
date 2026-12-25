package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

/** The setup list a PENDING clinic's admin may reach: exact method and path, nothing near it. */
class PendingClinicSetupTest {

    @ParameterizedTest
    @CsvSource({
            "GET, /api/v1/clinic/status, true",
            "GET, /api/v1/clinic/staff, true",
            "GET, /api/v1/clinic/staff/pending, true",
            "POST, /api/v1/clinic/staff/42/cancel, true",
            "POST, /api/v1/users/invite, true",
            "POST, /api/v1/users/42/invite, true",
            "GET, /api/v1/users/42, true",
            "GET, /api/v1/me/profile, true",
            "POST, /api/v1/auth/change-password, true",
            "POST, /api/v1/me/email-code, true",
            "POST, /api/v1/me/email-code/confirm, true",
            "GET, /api/v1/me/licence, true",
            "PUT, /api/v1/me/licence, true",
            "POST, /api/v1/me/licence, false",
            "GET, /api/v1/me/licence/x, false",
            "GET, /api/v1/me/email-code, false",
            "POST, /api/v1/me/profile, false",
            "GET, /api/v1/me/profile/x, false",
            "GET, /api/v1/clinic/staff/former, false",
            "GET, /api/v1/clinic/staff/people/42, false",
            "POST, /api/v1/clinic/staff/people/42/invite, false",
            "POST, /api/v1/clinic/staff/people/42/password-link, false",
            "GET, /api/v1/clinic/staff/, false",
            "GET, /api/v1/clinic/staff//pending, false",
            "DELETE, /api/v1/clinic/staff/pending, false",
            "GET, /api/v1/clinic/staff/pending/x, false",
            "POST, /api/v1/clinic/staff/42/revoke, false",
            "POST, /api/v1/clinic/staff/abc/cancel, false",
            "POST, /api/v1/users/abc/invite, false",
            "GET, /api/v1/users/42/invite, false",
            "PATCH, /api/v1/users/42, false",
            "GET, /api/v1/users, false",
            "GET, /api/v1/patients/search, false",
            "GET, /API/V1/CLINIC/STAFF, false",
            "GET, /api/v1/clinic/staff;x=1, false",
            "GET, /api/v1/clinic/staff%2Fpending, false",
    })
    void allows(String method, String path, boolean expected) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        assertThat(PendingClinicSetup.allows(request)).as(method + " " + path).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"/carepath, /carepath/api/v1/clinic/staff, true", "/carepath, /api/v1/clinic/staff, false"})
    void allows_readsThePathWithinTheContext(String context, String uri, boolean expected) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setContextPath(context);
        assertThat(PendingClinicSetup.allows(request)).isEqualTo(expected);
    }
}
