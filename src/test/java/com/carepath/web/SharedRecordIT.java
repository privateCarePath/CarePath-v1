package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.support.StaffFixtures.Member;

import tools.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What the doctor reads, and who else can't (SHR-6 to SHR-8, SHR-11, SHR-14). */
class SharedRecordIT extends SharingIntegrationTest {

    @Test
    void withoutConsent_noEndpointGivesALineOfAnotherClinic() throws Exception {
        long visit = visits.record(amal.auth(), atAmal, "Asthma");
        allergies.added(amal.auth(), atAmal, "Penicillin");
        assertNotShared();
        String code = shares.code(omar, atNile);
        assertNotShared();
        shares.open(account, code);
        assertNotShared();
        shares.refuse(account, code);
        assertNotShared();
        assertThat(shares.openings(atNile)).isZero();
        otherClinicsRowsAre404(visit);

        sharedByBoth();
        record();
        otherClinicsRowsAre404(visit);
        assertThat(raw(visits.get(omar.auth(), "/api/v1/patients/" + atNile + "/visits"))).doesNotContain("Asthma");
        assertThat(raw(allergies.list(omar.auth(), atNile))).doesNotContain("Penicillin");
    }

    private void otherClinicsRowsAre404(long visit) throws Exception {
        for (String path : List.of("/patients/" + atAmal, "/patients/" + atAmal + "/visits",
                "/patients/" + atAmal + "/allergies", "/patients/" + atAmal + "/record-share",
                "/patients/" + atAmal + "/record-share/record")) {
            assertThat(visits.get(omar.auth(), "/api/v1" + path).andReturn().getResponse().getStatus()).as(path)
                    .isEqualTo(404);
        }
        assertThat(visits.post(omar.auth(), "/api/v1/visits/" + visit + "/amend",
                Map.of("diagnosis", "x", "amendment_reason", "x")).andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void theRecordIsDividedByClinic_withNotesAndCorrections() throws Exception {
        long flu = visit(amal, atAmal, Map.of("diagnosis", "Flu", "notes", "Rest for two days",
                "visit_datetime", "2026-01-05T10:00:00Z"));
        amend(amal, flu, "Influenza A", "The test came back");
        visit(amal, atAmal, Map.of("diagnosis", "Checkup", "visit_datetime", "2026-03-05T10:00:00Z"));
        long wrong = visit(badr, atBadr, Map.of("diagnosis", "Wrong patient's words"));
        amend(badr, wrong, "Sprain", "Typed in the wrong file");
        voidVisit(badr, wrong);
        long own = visits.record(omar.auth(), atNile, "Seen at Nile");
        long share = sharedByBoth();

        var answer = shares.read(omar, atNile);
        JsonNode record = shares.json(answer, 200);
        String raw = answer.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(answer.andReturn().getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(own).isPositive();
        assertThat(raw).doesNotContain("Seen at Nile", "Wrong patient's words", nationalId, "01001234567", "\"id\"");
        assertThat(record.path("until").asString()).isNotBlank();
        assertThat(share).isPositive();
        assertThat(texts(record.path("clinics"), "clinic")).containsExactly("Amal Clinic", "Badr Clinic");

        JsonNode amals = record.path("clinics").get(0).path("visits");
        assertThat(texts(amals, "diagnosis")).containsExactly("Checkup", "Flu");
        JsonNode first = amals.get(1);
        assertThat(first.path("doctor_name").asString()).isEqualTo("Dr Aya");
        assertThat(first.path("doctor_specialty").asString()).isEqualTo("General Practice");
        assertThat(first.path("notes").asString()).isEqualTo("Rest for two days");
        assertThat(first.path("corrections").size()).isEqualTo(1);
        assertThat(first.path("corrections").get(0).path("diagnosis").asString()).isEqualTo("Influenza A");
        assertThat(first.path("corrections").get(0).path("reason").asString()).isEqualTo("The test came back");

        JsonNode badrs = record.path("clinics").get(1).path("visits");
        assertThat(texts(badrs, "diagnosis")).as("a correction outlives the visit it corrects").containsExactly("Sprain");
        assertThat(badrs.get(0).path("correction_reason").asString()).isEqualTo("Typed in the wrong file");
    }

    /** Not in the answer and not in any number (SHR-6), and what still stands is there. */
    @Test
    void aHiddenVisitAndAWithdrawnOne_leaveNoTrace() throws Exception {
        visits.record(amal.auth(), atAmal, "Stands");
        String before = withoutTimes(sharedAnswer(List.of(amal.facilityId())));

        visit(amal, atAmal, Map.of("diagnosis", "Kept from the patient", "patient_visible", false));
        voidVisit(amal, visits.record(amal.auth(), atAmal, "Voided"));
        long reported = visits.record(amal.auth(), atAmal, "Reported, then voided");
        dispute(reported, "Never happened to me");
        voidVisit(amal, reported);
        long corrected = visits.record(amal.auth(), atAmal, "Voided with its correction");
        voidVisit(amal, amend(amal, corrected, "Correction voided", "A reason nobody should read"));
        voidVisit(amal, corrected);

        assertThat(withoutTimes(sharedAnswer(List.of(amal.facilityId())))).isEqualTo(before);
    }

    @Test
    void aCorrectionThatWasWithdrawn_leavesTheVisitItCorrected() throws Exception {
        long visit = visits.record(amal.auth(), atAmal, "Bronchitis");
        dispute(visit, "It was only a cough");
        long correction = amend(amal, visit, "Cough", "The patient was right after all");
        voidVisit(amal, correction);
        String raw = sharedAnswer(List.of(amal.facilityId()));
        assertThat(raw).contains("Bronchitis", "It was only a cough")
                .doesNotContain("\"Cough\"", "The patient was right after all");
    }

    @Test
    void aReportedVisit_saysSo_withTheClinicsAnswer() throws Exception {
        long visit = visits.record(amal.auth(), atAmal, "Migraine");
        dispute(visit, "I had no headache");
        shares.json(visits.post(amal.auth(), "/api/v1/visits/" + visit + "/dispute/responses",
                Map.of("body", "It is what you told me")), 201);
        long right = visits.record(badr.auth(), atBadr, "Sprain");
        assertThat(visits.post(request -> {
            request.addHeader("Authorization", shares.bearer(account));
            return request;
        }, "/api/v1/portal/visits/" + right + "/confirm", Map.of()).andReturn().getResponse().getStatus()).isEqualTo(201);
        sharedByBoth();

        JsonNode clinics = record().path("clinics");
        JsonNode report = clinics.get(0).path("visits").get(0).path("report");
        assertThat(report.path("reason").asString()).isEqualTo("ATTENDED_BUT_CONTENT_WRONG");
        assertThat(report.path("detail").asString()).isEqualTo("I had no headache");
        assertThat(texts(report.path("answers"), "body")).containsExactly("It is what you told me");
        assertThat(clinics.get(1).path("visits").get(0).has("report")).as("confirmed").isFalse();
    }

    /** Never "none" for a clinic that wrote nothing (SHR-7). */
    @Test
    void allergies_sayWhatEachClinicWrote() throws Exception {
        allergies.added(amal.auth(), atAmal, "Penicillin");
        long removed = allergies.added(amal.auth(), atAmal, "Peanuts");
        assertThat(allergies.post(amal.auth(), "/api/v1/allergies/" + removed + "/remove",
                Map.of("reason", "Typed by mistake")).andReturn().getResponse().getStatus()).isLessThan(300);
        sharedByBoth();
        JsonNode clinics = record().path("clinics");
        assertThat(clinics.get(0).path("allergies").path("state").asString()).isEqualTo("LISTED");
        assertThat(texts(clinics.get(0).path("allergies").path("lines"), "substance")).containsExactly("Penicillin");
        assertThat(clinics.get(1).path("allergies").path("state").asString()).isEqualTo("NOT_RECORDED");
        assertThat(clinics.get(1).path("visits").size()).isZero();

        allergies.noneKnown(badr.auth(), atBadr);
        JsonNode asked = record().path("clinics").get(1).path("allergies");
        assertThat(asked.path("state").asString()).isEqualTo("NONE_KNOWN");
        assertThat(asked.path("none_known_at").asString()).isNotBlank();
    }

    @Test
    void anEmergencyFileLinkedToThePatients_isPartOfIt() throws Exception {
        long unknown = patients.openWithoutId(amal.auth(), Map.of("description", "Red coat"));
        visits.record(amal.auth(), unknown, "Fainted");
        shares.json(visits.post(amal.auth(), "/api/v1/patients/" + unknown + "/link", Map.of("main_patient_id", atAmal)), 200);
        assertThat(sharedAnswer(List.of(amal.facilityId()))).contains("Fainted");
    }

    /** The doctor can't tell that a clinic was left out: the answer is the one without it. */
    @Test
    void aClinicThePatientUnticked_isAsIfItWereNotThere() throws Exception {
        visits.record(amal.auth(), atAmal, "Asthma");
        visits.record(badr.auth(), atBadr, "Depression");
        String unticked = withoutTimes(sharedAnswer(List.of(amal.facilityId())));
        assertThat(unticked).doesNotContain("Depression", "Badr").contains("Asthma");
        unlink(badr, atBadr);
        assertThat(withoutTimes(sharedAnswer(List.of(amal.facilityId())))).isEqualTo(unticked);
    }

    @Test
    void onlyTheDoctorItWasSharedWith() throws Exception {
        sharedByBoth();
        Member colleague = staff.active(omar.facilityId(), StaffType.DOCTOR);
        Member elsewhere = doctor("Zahra Clinic", "Dr Ziad");
        for (Member other : List.of(colleague, elsewhere, amal)) {
            assertThat(shares.refused(shares.read(other, atNile), 404)).isEqualTo("RECORD_SHARE_NOT_FOUND");
        }
        assertThat(shares.json(shares.state(colleague, atNile), 200).path("state").asString()).isEqualTo("NONE");
        assertThat(shares.openings(atNile)).isZero();
        record();
    }

    @ParameterizedTest
    @EnumSource(value = StaffType.class, names = "DOCTOR", mode = EnumSource.Mode.EXCLUDE)
    void nobodyButADoctor(StaffType type) throws Exception {
        sharedByBoth();
        assertThat(shares.refused(shares.read(staff.active(omar.facilityId(), type), atNile), 403)).isEqualTo("FORBIDDEN");
    }

    @Test
    void eachReadingIsALineInTheDoctorsClinic_andNoneInTheOthers() throws Exception {
        sharedByBoth();
        int others = logged(atAmal) + logged(atBadr);
        record();
        record();
        assertThat(jdbc.queryForList("SELECT facility_id, user_id, person_id, actor_staff_types FROM access_log "
                + "WHERE action = 'VIEW_SHARED_RECORD' AND patient_id = ?", atNile)).hasSize(2).allSatisfy(line ->
                assertThat(line).containsEntry("facility_id", omar.facilityId()).containsEntry("user_id", omar.userId())
                        .containsEntry("person_id", portal.personOf(atNile)).containsEntry("actor_staff_types", "DOCTOR"));
        assertThat(logged(atAmal) + logged(atBadr)).isEqualTo(others);
        assertThat(administratorsLog(amal, atAmal)).contains("REGISTER_PATIENT")
                .doesNotContain("VIEW_SHARED_RECORD", "Omar", "Nile");
        assertThat(administratorsLog(omar, atNile)).contains("VIEW_SHARED_RECORD", "Dr Omar")
                .doesNotContain("Amal Clinic", "Badr Clinic");
    }

    private String administratorsLog(Member clinic, long file) throws Exception {
        long fileNo = jdbc.queryForObject("SELECT file_no FROM patient WHERE id = ?", Long.class, file);
        return raw(visits.get(staff.active(clinic.facilityId(), StaffType.ADMIN).auth(),
                "/api/v1/clinic/access-log?everything=true&file_no=" + fileNo));
    }

    @Test
    void aReadingThatCantBeLogged_givesNothing() throws Exception {
        visits.record(amal.auth(), atAmal, "Asthma");
        sharedByBoth();
        jdbc.execute("ALTER TABLE access_log ADD CONSTRAINT ck_test_no_line CHECK (action <> 'VIEW_SHARED_RECORD' "
                + "OR patient_id <> " + atNile + ") NOT VALID");
        try {
            var response = shares.read(omar, atNile).andReturn().getResponse();
            assertThat(response.getStatus()).isGreaterThanOrEqualTo(400);
            assertThat(response.getContentAsString()).doesNotContain("Asthma", "Amal");
        } finally {
            jdbc.execute("ALTER TABLE access_log DROP CONSTRAINT ck_test_no_line");
        }
        assertThat(shares.openings(atNile)).isZero();
        record();
    }

    // ------------------------------------------------------------------

    private String sharedAnswer(List<Long> clinics) throws Exception {
        shares.shared(omar, atNile, account, clinics);
        return raw(shares.read(omar, atNile));
    }

    private static String raw(org.springframework.test.web.servlet.ResultActions answer) throws Exception {
        return answer.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** Two shares end at different moments; the rest must be the same. */
    private static String withoutTimes(String record) {
        return record.replaceFirst("\"until\":\"[^\"]*\"", "");
    }

    private int logged(long file) {
        return jdbc.queryForObject("SELECT count(*) FROM access_log WHERE patient_id = ?", Integer.class, file);
    }
}
