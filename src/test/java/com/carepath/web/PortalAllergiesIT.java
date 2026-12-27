package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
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
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The patient reads their allergies, clinic by clinic (ALG-12). */
@AutoConfigureMockMvc
class PortalAllergiesIT extends IntegrationTest {

    private static final String MINE = "/api/v1/portal/allergies";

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

    private StaffFixtures staff;
    private PatientFixtures patients;
    private PortalFixtures portal;
    private AllergyFixtures allergies;
    private Member doctor;
    private long patient;
    private long account;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        allergies = new AllergyFixtures(mockMvc, mapper, jdbc);
        doctor = doctorAt("B Clinic");
        jdbc.update("UPDATE app_user SET full_name = 'Hany Mourad' WHERE id = ?", doctor.userId());
        patient = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        account = portal.activeAccount(doctor, patient, PortalFixtures.email(), "hash");
        token = jwt.issuePatient(account, 0);
    }

    /** In the order the home page lists the clinics. */
    @Test
    void eachLinkedClinic_withItsAnswer() throws Exception {
        Member second = doctorAt("A Clinic");
        Member third = doctorAt("C Clinic");
        fileAt(third);
        allergies.add(doctor.auth(), patient, "Penicillin", "rash").andExpect(status().isCreated());
        allergies.add(doctor.auth(), patient, "Dust", null).andExpect(status().isCreated());
        allergies.noneKnown(second.auth(), fileAt(second)).andExpect(status().isOk());

        JsonNode clinics = mine();

        assertThat(clinics.valueStream().map(c -> c.path("clinic").asString() + " " + c.path("state").asString()))
                .containsExactly("A Clinic NONE_KNOWN", "B Clinic LISTED", "C Clinic NOT_RECORDED");
        assertThat(clinics.get(0).path("none_known_at").asString()).isNotBlank();
        assertThat(clinics.get(0).path("allergies")).isEmpty();
        assertThat(AllergyFixtures.substances(clinics.get(1))).containsExactly("Penicillin", "Dust");
        assertThat(fields(clinics.get(1).path("allergies").get(0)))
                .containsExactlyInAnyOrder("substance", "reaction", "recorded_at");
        assertThat(fields(clinics.get(2))).containsExactlyInAnyOrder("clinic", "state", "allergies");
    }

    @Test
    void noStaffName_noReason_noEarlierEntry() throws Exception {
        long line = allergies.added(doctor.auth(), patient, "Penicilin");
        allergies.post(doctor.auth(), "/api/v1/allergies/" + line + "/correct",
                Map.of("substance", "Amoxicillin", "reason", "Wrong box")).andExpect(status().isCreated());

        String answer = mine().toString();

        assertThat(answer).contains("Amoxicillin").doesNotContain("Penicilin", "Wrong box", "Hany", "DOCTOR");
    }

    /** Review Focus 5: the first answer was given before anybody thought of the allergy. */
    @Test
    void noneKnown_thenAnAllergyRemoved_isNotRecorded() throws Exception {
        allergies.noneKnown(doctor.auth(), patient).andExpect(status().isOk());
        long line = allergies.added(doctor.auth(), patient, "Dust");
        assertThat(mine().get(0).path("state").asString()).isEqualTo("LISTED");

        allergies.post(doctor.auth(), "/api/v1/allergies/" + line + "/remove", Map.of("reason", "Tested"))
                .andExpect(status().isOk());

        JsonNode clinic = mine().get(0);
        assertThat(clinic.path("state").asString()).isEqualTo("NOT_RECORDED");
        assertThat(clinic.path("allergies")).isEmpty();
        assertThat(clinic.has("none_known_at")).isFalse();
    }

    @Test
    void anEmergencyFileLinkedToTheirs_counts() throws Exception {
        allergies.noneKnown(doctor.auth(), patient).andExpect(status().isOk());
        long emergency = patients.openWithoutId(doctor.auth(), Map.of());
        allergies.added(doctor.auth(), emergency, "Latex");
        assertThat(mine().get(0).path("state").asString()).isEqualTo("NONE_KNOWN");

        allergies.post(doctor.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", patient))
                .andExpect(status().isOk());

        assertThat(mine()).hasSize(1);
        assertThat(AllergyFixtures.substances(mine().get(0))).containsExactly("Latex");
    }

    @Test
    void removedAccess_endsIt() throws Exception {
        allergies.added(doctor.auth(), patient, "Dust");
        portal.remove(staff.active(doctor.facilityId(), StaffType.ADMIN), patient, "Asked to leave")
                .andExpect(status().is2xxSuccessful());

        assertThat(mine()).isEmpty();
    }

    @Test
    void aSuspendedClinic_stays() throws Exception {
        allergies.added(doctor.auth(), patient, "Dust");
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", doctor.facilityId());

        assertThat(AllergyFixtures.substances(mine().get(0))).containsExactly("Dust");
    }

    /** At the same clinic, and the same person's file at a clinic that isn't linked. */
    @Test
    void anotherPatientsAllergies_neverShow() throws Exception {
        long stranger = patients.register(doctor.auth(), PatientFixtures.nationalId(1975), "Sara Omar", "01001234599");
        allergies.added(doctor.auth(), stranger, "Eggs");
        Member elsewhere = doctorAt("D Clinic");
        allergies.added(elsewhere.auth(), samePerson(elsewhere), "Milk");

        assertThat(mine()).singleElement()
                .satisfies(clinic -> assertThat(clinic.path("state").asString()).isEqualTo("NOT_RECORDED"));
    }

    @Test
    void eachRead_logsOneLinePerFile_whichTheirOwnLogLeavesOut() throws Exception {
        Member second = doctorAt("A Clinic");
        long there = fileAt(second);

        mine();

        assertThat(allergies.logged(patient)).containsExactly("PORTAL_VIEW_ALLERGIES");
        assertThat(allergies.logged(there)).containsExactly("PORTAL_VIEW_ALLERGIES");
        assertThat(allergies.read(read("/api/v1/portal/access-log"), 200).path("items").valueStream()
                .map(line -> line.path("activity").asString())).containsExactly("REGISTERED");
    }

    @Test
    void itSpendsTheSharedAllowance_andARefusedReadLeavesNoLine() throws Exception {
        for (int i = 0; i < 15; i++) {
            read(MINE).andExpect(status().isOk());
            read("/api/v1/portal/visits").andExpect(status().isOk());
        }

        read(MINE).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("PORTAL_VISITS_RATE_LIMITED"));
        assertThat(allergies.logged(patient)).hasSize(15);
    }

    @Test
    void staffAndOperators_areRefused() throws Exception {
        mockMvc.perform(get(MINE).with(doctor.auth())).andExpect(status().isForbidden());
        mockMvc.perform(get(MINE).with(platformAdmin(1L))).andExpect(status().isForbidden());
        mockMvc.perform(get(MINE)).andExpect(status().isUnauthorized());
    }

    private Member doctorAt(String clinic) {
        long id = staff.verifiedClinic();
        jdbc.update("UPDATE facility SET name = ? WHERE id = ?", clinic, id);
        return staff.active(id, StaffType.DOCTOR);
    }

    private long fileAt(Member member) {
        long file = samePerson(member);
        portal.link(account, file, member);
        return file;
    }

    private long samePerson(Member member) {
        long file = patients.insert(member.facilityId(), 501, "Mona Ali", "01001234567", "F");
        jdbc.update("UPDATE patient SET person_id = ? WHERE id = ?", portal.personOf(patient), file);
        return file;
    }

    private static List<String> fields(JsonNode node) {
        List<String> fields = new ArrayList<>();
        node.propertyNames().forEach(fields::add);
        return fields;
    }

    private JsonNode mine() throws Exception {
        return allergies.read(read(MINE), 200);
    }

    private ResultActions read(String path) throws Exception {
        return mockMvc.perform(get(path).header("Authorization", "Bearer " + token));
    }
}
