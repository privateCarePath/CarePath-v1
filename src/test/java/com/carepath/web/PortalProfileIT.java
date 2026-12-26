package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The portal home: the identity line and the clinics linked now (POR-8, POR-9). */
@AutoConfigureMockMvc
class PortalProfileIT extends IntegrationTest {

    private static final String PASSWORD = "Patient-Pass-42";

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

    private StaffFixtures staff;
    private PatientFixtures patients;
    private PortalFixtures portal;
    private Member deskA;
    private Member deskB;
    private String card;
    private String email;
    private long atA;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        deskA = desk("Zamalek Clinic");
        deskB = desk("Alexandria Clinic");
        card = PatientFixtures.nationalId(1980);
        email = PortalFixtures.email();
        atA = patients.register(deskA.auth(), card, "Mona Ali", "01001234567");
    }

    @Test
    void me_showsTheIdentityLineAndTheLinkedClinics() throws Exception {
        String token = setUpAccount();
        long atB = patients.register(deskB.auth(), card, "Mona Ali", "01001234567");
        addClinic(deskB, atB);

        String body = me(token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("Mona Ali"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.identity_verified").value(true))
                .andExpect(jsonPath("$.identity_verified_at").exists())
                .andExpect(jsonPath("$.identity_verified_clinic").value("Alexandria Clinic"))
                .andExpect(jsonPath("$.clinics.length()").value(2))
                .andExpect(jsonPath("$.clinics[0].name").value("Alexandria Clinic"))
                .andExpect(jsonPath("$.clinics[0].id").value(deskB.facilityId()))
                .andExpect(jsonPath("$.clinics[1].name").value("Zamalek Clinic"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(card).doesNotContain(hasher.hash(card));
    }

    @Test
    void me_afterAccessIsRemovedAndGivenAgain_listsTheClinicAgain() throws Exception {
        String token = setUpAccount();
        portal.remove(staff.active(deskA.facilityId(), StaffType.ADMIN), atA, "Asked to leave")
                .andExpect(status().isOk());
        me(token).andExpect(status().isOk()).andExpect(jsonPath("$.clinics").isEmpty());

        addClinic(deskA, atA);
        me(token).andExpect(jsonPath("$.clinics[0].name").value("Zamalek Clinic"));
        send("login", Map.of("email", email, "password", PASSWORD)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient_account_link WHERE patient_id = ?",
                Integer.class, atA)).as("a new row, the old one kept").isEqualTo(2);
    }

    @Test
    void me_withNoActiveLink_is200_withNoClinics() throws Exception {
        String token = setUpAccount();
        jdbc.update("UPDATE patient_account_link SET unlinked_at = now(), unlink_reason = 'x' WHERE patient_id = ?", atA);
        me(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").doesNotExist())
                .andExpect(jsonPath("$.identity_verified_clinic").doesNotExist())
                .andExpect(jsonPath("$.clinics").isArray()).andExpect(jsonPath("$.clinics").isEmpty());
    }

    /** What a clinic treats can itself be health information, so an account learns only of clinics linked to it. */
    @Test
    void me_doesNotNameAClinicThatIsNotLinked_norItsNameForThePatient() throws Exception {
        long atB = patients.register(deskB.auth(), card, "M. Aly", "01001234560");
        String token = token(send("setup", Map.of("token", portal.setupToken(deskB, atB, card),
                "email", email, "password", PASSWORD)));
        portal.setupToken(deskA, atA, card);

        String body = me(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("M. Aly"))
                .andExpect(jsonPath("$.identity_verified").value(true))
                .andExpect(jsonPath("$.identity_verified_at").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("Zamalek").doesNotContain("Mona Ali");
    }

    /** POR-12: a suspended clinic's history stays the patient's. */
    @Test
    void me_keepsASuspendedClinic() throws Exception {
        String token = setUpAccount();
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", deskA.facilityId());
        me(token).andExpect(status().isOk()).andExpect(jsonPath("$.clinics[0].name").value("Zamalek Clinic"));
    }

    @Test
    void me_showsOnlyTheCallersOwnAccount() throws Exception {
        String mona = setUpAccount();
        String otherCard = PatientFixtures.nationalId(1981);
        long huda = patients.register(deskB.auth(), otherCard, "Huda Said", "01001234568");
        String otherEmail = PortalFixtures.email();
        String token = token(send("setup", Map.of("token", portal.setupToken(deskB, huda, otherCard),
                "email", otherEmail, "password", PASSWORD)));
        me(token).andExpect(jsonPath("$.full_name").value("Huda Said")).andExpect(jsonPath("$.email").value(otherEmail))
                .andExpect(jsonPath("$.clinics.length()").value(1));
        me(mona).andExpect(jsonPath("$.email").value(email));
    }

    @Test
    void me_withoutAToken_is401() throws Exception {
        mockMvc.perform(get("/api/v1/portal/me")).andExpect(status().isUnauthorized());
    }

    private Member desk(String clinicName) {
        long clinic = staff.verifiedClinic();
        jdbc.update("UPDATE facility SET name = ? WHERE id = ?", clinicName, clinic);
        return staff.active(clinic, StaffType.RECEPTIONIST);
    }

    /** Access given at A and setup finished; returns the access token. */
    private String setUpAccount() throws Exception {
        return token(send("setup", Map.of("token", portal.setupToken(deskA, atA, card),
                "email", email, "password", PASSWORD)));
    }

    private String token(ResultActions result) throws Exception {
        return portal.json(result.andExpect(status().isOk())).path("token").asText();
    }

    private ResultActions me(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/portal/me").header("Authorization", "Bearer " + token));
    }

    private void addClinic(Member desk, long patient) throws Exception {
        send("link", Map.of("token", portal.setupToken(desk, patient, card), "email", email, "password", PASSWORD))
                .andExpect(status().isOk());
    }

    private ResultActions send(String route, Map<String, String> body) throws Exception {
        return mockMvc.perform(post("/api/v1/portal/auth/" + route).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }
}
