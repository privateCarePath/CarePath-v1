package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.patient.PatientFiles;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.AllergyFixtures;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/** A link undone while the list is being read: the answer is the one before it, never "none" for a listed allergy. */
@AutoConfigureMockMvc
class AllergyListSnapshotIT extends IntegrationTest {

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
    @MockitoSpyBean
    PatientFiles files;

    @Test
    void aLinkUndoneMeanwhile_neverTurnsAnAllergyIntoNone() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        AllergyFixtures allergies = new AllergyFixtures(mockMvc, mapper, jdbc);
        Member doctor = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        long main = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        long emergency = patients.openWithoutId(doctor.auth(), Map.of());
        allergies.noneKnown(doctor.auth(), main).andExpect(status().isOk());
        allergies.added(doctor.auth(), emergency, "Penicillin");
        allergies.post(doctor.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", main))
                .andExpect(status().isOk());

        // The file is read by now, and says that it is linked. Another request commits the undo right there.
        doAnswer(call -> {
            CompletableFuture.runAsync(() -> undo(allergies, doctor, emergency)).join();
            return call.callRealMethod();
        }).doCallRealMethod().when(AopTestUtils.<PatientFiles>getUltimateTargetObject(files)).together(any());

        assertThat(AllergyFixtures.substances(allergies.listed(doctor.auth(), emergency))).containsExactly("Penicillin");
        assertThat(AllergyFixtures.substances(allergies.listed(doctor.auth(), emergency))).containsExactly("Penicillin");
        assertThat(allergies.listed(doctor.auth(), main).path("state").asString()).isEqualTo("NONE_KNOWN");
    }

    private static void undo(AllergyFixtures allergies, Member doctor, long file) {
        try {
            allergies.post(doctor.auth(), "/api/v1/patients/" + file + "/unlink", Map.of()).andExpect(status().isOk());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
