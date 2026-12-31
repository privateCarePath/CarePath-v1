package com.carepath.web;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.AllergyFixtures;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.ShareFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Mona is a patient of Amal Clinic and Badr Clinic, both linked to their portal account, and now visits Dr Omar at Nile
 * Clinic, which isn't linked.
 */
@AutoConfigureMockMvc
abstract class SharingIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    ArabicNameNormalizer names;
    @Autowired
    NationalIdHasher hasher;
    @Autowired
    JwtService jwt;

    StaffFixtures staff;
    PatientFixtures patients;
    PortalFixtures portal;
    VisitFixtures visits;
    AllergyFixtures allergies;
    ShareFixtures shares;

    String nationalId;
    Member amal;
    Member badr;
    Member omar;
    long atAmal;
    long atBadr;
    long atNile;
    long account;

    @BeforeEach
    void aPatientOfTwoClinics_visitsAThird() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        allergies = new AllergyFixtures(mockMvc, mapper, jdbc);
        shares = new ShareFixtures(mockMvc, mapper, jdbc, jwt);
        nationalId = PatientFixtures.nationalId(1980);
        amal = doctor("Amal Clinic", "Dr Aya");
        badr = doctor("Badr Clinic", "Dr Bassem");
        omar = doctor("Nile Clinic", "Dr Omar");
        atAmal = register(amal);
        atBadr = register(badr);
        atNile = register(omar);
        account = portal.activeAccount(amal, atAmal, PortalFixtures.email(), "x");
        portal.link(account, atBadr, badr);
    }

    Member doctor(String clinic, String name) {
        long facility = staff.verifiedClinic();
        jdbc.update("UPDATE facility SET name = ? WHERE id = ?", clinic, facility);
        Member doctor = staff.active(facility, StaffType.DOCTOR);
        jdbc.update("UPDATE app_user SET full_name = ? WHERE id = ?", name, doctor.userId());
        return doctor;
    }

    private long register(Member by) throws Exception {
        return patients.register(by.auth(), nationalId, "Mona Ali", "01001234567");
    }

    /** Somebody else, a patient of Nile Clinic and of Amal Clinic, with an account. */
    long strangersAccount() throws Exception {
        long file = patients.register(amal.auth(), PatientFixtures.nationalId(1975), "Huda Samy", "01001234568");
        return portal.activeAccount(amal, file, PortalFixtures.email(), "x");
    }

    long visit(Member by, long file, Map<String, Object> body) throws Exception {
        return shares.json(visits.post(by.auth(), "/api/v1/patients/" + file + "/visits", body), 201).path("id").asLong();
    }

    long amend(Member by, long visit, String diagnosis, String reason) throws Exception {
        return shares.json(visits.post(by.auth(), "/api/v1/visits/" + visit + "/amend",
                Map.of("diagnosis", diagnosis, "amendment_reason", reason)), 201).path("id").asLong();
    }

    void voidVisit(Member doctorsClinic, long visit) throws Exception {
        Member admin = staff.active(doctorsClinic.facilityId(), StaffType.ADMIN);
        int status = visits.post(admin.auth(), "/api/v1/visits/" + visit + "/void", Map.of("reason", "Wrong file"))
                .andReturn().getResponse().getStatus();
        if (status >= 300) {
            throw new AssertionError("Voiding answered " + status);
        }
    }

    /** The clinic takes the patient's portal access away. */
    void unlink(Member clinic, long file) throws Exception {
        Member admin = staff.active(clinic.facilityId(), StaffType.ADMIN);
        int status = portal.remove(admin, file, "Asked for it").andReturn().getResponse().getStatus();
        if (status >= 300) {
            throw new AssertionError("Unlinking answered " + status);
        }
    }

    /** Somebody finishes a setup link that this clinic gave, with a new password. */
    ResultActions setsUpAgain(Member clinic, long file) throws Exception {
        return finishesSetup(setupToken(clinic, file));
    }

    String setupToken(Member clinic, long file) throws Exception {
        return portal.setupToken(staff.active(clinic.facilityId(), StaffType.RECEPTIONIST), file, nationalId);
    }

    ResultActions finishesSetup(String token) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/portal/auth/setup")
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("token", token,
                        "email", PortalFixtures.email(), "password", "another-Passw0rd"))));
    }

    void dispute(long visit, String words) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("reason", "ATTENDED_BUT_CONTENT_WRONG", "detail", words));
        int status = mockMvc.perform(MockMvcRequestBuilders
                        .post("/api/v1/portal/visits/{id}/dispute", visit)
                        .header("Authorization", shares.bearer(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andReturn().getResponse().getStatus();
        if (status != 201) {
            throw new AssertionError("Reporting answered " + status);
        }
    }

    /** Omar reads what was shared. */
    JsonNode record() throws Exception {
        return shares.json(shares.read(omar, atNile), 200);
    }

    long sharedByBoth() throws Exception {
        return shares.shared(omar, atNile, account, List.of(amal.facilityId(), badr.facilityId()));
    }

    void assertNotShared() throws Exception {
        String code = shares.refused(shares.read(omar, atNile), 404);
        if (!"RECORD_SHARE_NOT_FOUND".equals(code)) {
            throw new AssertionError("Expected RECORD_SHARE_NOT_FOUND, got " + code);
        }
    }

    static List<String> texts(JsonNode list, String field) {
        return list.valueStream().map(item -> item.path(field).asString("")).toList();
    }
}
