package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** AUTH-R22: the staff refresh cookie, ported from legacy (portal cases move to A7, D16). */
@AutoConfigureMockMvc
class RefreshCookieIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private ObjectMapper objectMapper;

    private MvcResult login() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        Member admin = staff.active(staff.verifiedClinic(), StaffType.ADMIN);
        staff.password(admin, AuthIT.PASSWORD, passwordEncoder);
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", staff.email(admin),
                                "password", AuthIT.PASSWORD, "facility_id", admin.facilityId()))))
                .andExpect(status().isOk()).andReturn();
    }

    @Test
    void login_setsTheCookie_withEveryAttribute_andPutsNoTokenInTheBody() throws Exception {
        MvcResult result = login();
        String header = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);

        assertThat(header).startsWith("carepath_refresh=").contains("Path=/api/v1/auth").contains("HttpOnly")
                .contains("Secure").contains("SameSite=Strict").contains("Max-Age=2592000");
        String cookieValue = AuthIT.refreshCookie(result).getValue();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(cookieValue).doesNotContain("refresh");
    }

    @Test
    void refresh_succeedsWithOnlyTheCookie() throws Exception {
        Cookie cookie = AuthIT.refreshCookie(login());

        mockMvc.perform(post("/api/v1/auth/refresh").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access_token").isNotEmpty())
                .andExpect(jsonPath("$.expires_in").value(900));
    }

    @Test
    void refresh_is401_whenTheCookieIsAbsent() throws Exception {
        mockMvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void refresh_rotates_andTheSupersededTokenIsRejected() throws Exception {
        Cookie first = AuthIT.refreshCookie(login());
        MvcResult rotated = mockMvc.perform(post("/api/v1/auth/refresh").cookie(first)).andExpect(status().isOk())
                .andReturn();
        Cookie second = AuthIT.refreshCookie(rotated);
        assertThat(second.getValue()).isNotEqualTo(first.getValue());
        assertThat(rotated.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("SameSite=Strict");

        mockMvc.perform(post("/api/v1/auth/refresh").cookie(first)).andExpect(status().isUnauthorized());
    }

    @Test
    void logout_clearsTheCookie_andRevokesServerSide_soItCannotBeReplayed() throws Exception {
        Cookie cookie = AuthIT.refreshCookie(login());

        MvcResult logout = mockMvc.perform(post("/api/v1/auth/logout").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andReturn();
        assertThat(logout.getResponse().getHeader(HttpHeaders.SET_COOKIE))
                .contains("Max-Age=0").contains("Path=/api/v1/auth").contains("SameSite=Strict");

        mockMvc.perform(post("/api/v1/auth/refresh").cookie(cookie)).andExpect(status().isUnauthorized());
    }

    @Test
    void logout_withoutACookie_isStillOk() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout")).andExpect(status().isOk());
    }

    @Test
    void theCookieDoesNotAuthenticateAnOrdinaryApiRequest() throws Exception {
        Cookie cookie = AuthIT.refreshCookie(login());

        mockMvc.perform(get("/api/v1/clinic/staff").cookie(cookie)).andExpect(status().isUnauthorized());
    }
}
