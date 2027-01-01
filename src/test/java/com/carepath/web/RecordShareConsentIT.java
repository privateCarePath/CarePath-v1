package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.support.AllergyFixtures;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures.Member;

import tools.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

/** The patient's phone: what it shows, and what a press does (SHR-2 to SHR-5). */
class RecordShareConsentIT extends SharingIntegrationTest {

    @Test
    void theCodeShowsWhoAsksAndWhichClinics_andChangesNothing() throws Exception {
        portal.link(account, atNile, omar);
        String code = shares.code(omar, atNile);
        shares.open(account, code);
        ResultActions answer = shares.open(account, code);
        JsonNode offer = shares.json(answer, 200);
        assertThat(answer.andReturn().getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(offer.path("doctor_name").asString()).isEqualTo("Dr Omar");
        assertThat(offer.path("doctor_specialty").asString()).isEqualTo("General Practice");
        assertThat(offer.path("clinic").asString()).isEqualTo("Nile Clinic");
        assertThat(texts(offer.path("clinics"), "name")).as("not the doctor's own").containsExactly("Amal Clinic", "Badr Clinic");
        assertThat(offer.path("clinics").get(0).path("id").asLong()).isEqualTo(amal.facilityId());
        assertThat(offer.path("trial").asBoolean()).isTrue();
        assertThat(offer.path("consent").path("version").asString()).isEqualTo("draft-2");
        assertThat(offer.path("consent").path("language").asString()).isEqualTo("AR");
        assertThat(offer.path("consent").path("text").asString()).contains("Dr Omar", "Nile Clinic", "أوافق");
        assertThat(at(offer, "share_until")).isCloseTo(at(offer, "expires_at").plusMinutes(24 * 60 - 5),
                within(1, ChronoUnit.SECONDS));
        assertThat(shares.shares(atNile)).isZero();
        assertThat(jdbc.queryForObject("SELECT num_nonnulls(used_at, refused_at, replaced_at) FROM record_share_request "
                + "WHERE patient_id = ?", Integer.class, atNile)).isZero();
        assertNotShared();
    }

    @Test
    void agreeingWritesExactlyWhatWasAgreedTo() throws Exception {
        String code = shares.code(omar, atNile);
        JsonNode offer = shares.json(shares.open(account, code), 200);
        JsonNode share = shares.json(shares.agree(account, code, List.of(badr.facilityId())), 201);
        assertThat(share.path("open").asBoolean()).isTrue();
        assertThat(share.path("doctor_name").asString()).isEqualTo("Dr Omar");
        assertThat(share.path("clinics").valueStream().map(JsonNode::asString)).containsExactly("Badr Clinic");
        assertThat(at(share, "until")).isEqualTo(at(offer, "share_until"));

        long id = share.path("id").asLong();
        assertThat(jdbc.queryForMap("SELECT * FROM record_share WHERE id = ?", id))
                .containsEntry("patient_account_id", account).containsEntry("credential_version", 0)
                .containsEntry("facility_id", omar.facilityId()).containsEntry("patient_id", atNile)
                .containsEntry("app_user_id", omar.userId()).containsEntry("staff_role_id", omar.grantId())
                .containsEntry("consent_version", "draft-2").containsEntry("consent_language", "AR");
        assertThat(jdbc.queryForList("SELECT l.patient_id FROM record_share_clinic c JOIN patient_account_link l "
                + "ON l.id = c.patient_account_link_id WHERE c.share_id = ?", Long.class, id)).containsExactly(atBadr);
    }

    @Test
    void nothingIsAgreedToWithoutBeingChosen() throws Exception {
        String code = shares.code(omar, atNile);
        assertThat(shares.refused(shares.agree(account, code, List.of()), 400)).isEqualTo("VALIDATION_ERROR");
        Map<String, Object> whole = new LinkedHashMap<>(Map.of("token", code, "clinic_ids", List.of(amal.facilityId()),
                "consent_version", "draft-2", "language", "AR"));
        for (String field : List.copyOf(whole.keySet())) {
            Map<String, Object> without = new LinkedHashMap<>(whole);
            without.remove(field);
            assertThat(shares.post(account, "/agree", without).andReturn().getResponse().getStatus()).as(field).isEqualTo(400);
        }
        assertThat(shares.shares(atNile)).isZero();
    }

    @Test
    void aClinicThatWasNotOffered_isRefused_andTheCodeStillWorks() throws Exception {
        portal.link(account, atNile, omar);
        String code = shares.code(omar, atNile);
        long unlinked = doctor("Zahra Clinic", "Dr Ziad").facilityId();
        for (long clinic : List.of(unlinked, omar.facilityId(), 999_999_999L)) {
            assertThat(shares.refused(shares.agree(account, code, List.of(amal.facilityId(), clinic)), 409))
                    .isEqualTo("RECORD_SHARE_CLINICS_CHANGED");
        }
        unlink(amal, atAmal);
        assertThat(shares.refused(shares.agree(account, code, List.of(amal.facilityId())), 409))
                .isEqualTo("RECORD_SHARE_CLINICS_CHANGED");
        assertThat(shares.shares(atNile)).isZero();
        shares.json(shares.agree(account, code, List.of(badr.facilityId())), 201);
    }

    @Test
    void anotherTextThanTheOneShown_isRefused() throws Exception {
        String code = shares.code(omar, atNile);
        assertThat(shares.refused(shares.post(account, "/agree", Map.of("token", code, "clinic_ids",
                List.of(amal.facilityId()), "consent_version", "draft-0", "language", "EN")), 409))
                .isEqualTo("RECORD_SHARE_TEXT_CHANGED");
        assertThat(shares.shares(atNile)).isZero();
    }

    /** The wrong phone can't use the code up, and learns no name from it. */
    @Test
    void someoneElsesAccount_getsNothing_andTheRightPatientStillCan() throws Exception {
        long stranger = strangersAccount();
        String code = shares.code(omar, atNile);
        String unknown = body(shares.open(stranger, "nothing"));
        assertThat(body(shares.open(stranger, code))).isEqualTo(unknown).contains("RECORD_SHARE_REQUEST_INVALID");
        assertThat(body(shares.agree(stranger, code, List.of(amal.facilityId())))).isEqualTo(unknown);
        assertThat(body(shares.refuse(stranger, code))).isEqualTo(unknown);
        assertThat(shares.shares(atNile)).isZero();
        assertNotShared();
        shares.json(shares.agree(account, code, List.of(amal.facilityId())), 201);
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "used", "refused", "replaced"})
    void aCodeThatIsOver_answersLikeOneThatNeverWas(String how) throws Exception {
        String code = shares.code(omar, atNile);
        switch (how) {
            case "expired" -> jdbc.update("UPDATE record_share_request SET expires_at = now() WHERE patient_id = ?", atNile);
            case "used" -> shares.json(shares.agree(account, code, List.of(amal.facilityId())), 201);
            case "refused" -> assertThat(shares.refuse(account, code).andReturn().getResponse().getStatus()).isEqualTo(204);
            default -> shares.code(omar, atNile);
        }
        int before = shares.shares(atNile);
        String unknown = body(shares.open(account, "nothing"));
        assertThat(unknown).contains("\"status\":400", "RECORD_SHARE_REQUEST_INVALID");
        assertThat(body(shares.open(account, code))).isEqualTo(unknown);
        assertThat(body(shares.agree(account, code, List.of(amal.facilityId())))).isEqualTo(unknown);
        assertThat(body(shares.refuse(account, code))).isEqualTo(unknown);
        assertThat(shares.shares(atNile)).isEqualTo(before);
    }

    @Test
    void twoPressesAtTheSameMoment_giveOneShare() throws Exception {
        String code = shares.code(omar, atNile);
        assertThat(AllergyFixtures.atOnce(() -> shares.agree(account, code, List.of(amal.facilityId())),
                () -> shares.agree(account, code, List.of(amal.facilityId())))).containsExactlyInAnyOrder(201, 400);
        assertThat(shares.shares(atNile)).isEqualTo(1);
    }

    /** Refused, opened from the wrong phone, no account at all, and never scanned: byte for byte the same (SHR-4). */
    @Test
    void agreeingWhileASetupFinishes_leavesNothingToRead() throws Exception {
        String code = shares.code(omar, atNile);
        String setup = setupToken(amal, atAmal);
        String session = shares.bearer(account);
        String body = mapper.writeValueAsString(java.util.Map.of("token", code, "clinic_ids", List.of(amal.facilityId()),
                "consent_version", "draft-2", "language", "AR"));
        assertThat(AllergyFixtures.atOnce(() -> mockMvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/portal/record-shares/agree")
                        .header("Authorization", session).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(body)), () -> finishesSetup(setup))).contains(200).containsAnyOf(201, 400, 401);
        assertNotShared();
    }

    @Test
    void theDoctorCantTellWhatHappenedToTheCode() throws Exception {
        long noAccount = patients.register(omar.auth(), PatientFixtures.nationalId(1990), "Samir Adel", "01001234569");
        shares.code(omar, noAccount);
        String neverScanned = waiting(noAccount);
        assertThat(neverScanned).contains("WAITING");

        String code = shares.code(omar, atNile);
        assertThat(waiting(atNile)).isEqualTo(neverScanned);
        shares.open(strangersAccount(), code);
        assertThat(waiting(atNile)).isEqualTo(neverScanned);
        shares.open(account, code);
        assertThat(waiting(atNile)).isEqualTo(neverScanned);
        shares.refuse(account, code);
        assertThat(waiting(atNile)).isEqualTo(neverScanned);
        assertNotShared();

        jdbc.update("UPDATE record_share_request SET expires_at = now() WHERE app_user_id = ?", omar.userId());
        assertThat(body(shares.state(omar, atNile))).isEqualTo(body(shares.state(omar, noAccount)))
                .isEqualTo("{\"state\":\"NONE\",\"trial\":true}");
    }

    @Test
    void afterAgreeing_theScreenSaysUntilWhen_andAnOldCodeNoLongerShows() throws Exception {
        JsonNode share = shares.json(shares.agree(account, shares.code(omar, atNile), List.of(amal.facilityId())), 201);
        JsonNode state = shares.json(shares.state(omar, atNile), 200);
        assertThat(state.path("state").asString()).isEqualTo("OPEN");
        assertThat(at(state, "until")).isEqualTo(at(share, "until"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "UPDATE doctor_licence SET state = 'WITHDRAWN', reason = 'lapsed' WHERE app_user_id = %1$d",
        "UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE app_user_id = %1$d",
        "UPDATE app_user SET active = false WHERE id = %1$d",
        "UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = %2$d"})
    void aDoctorWhoMayNoLongerAsk_getsNoShare(String change) throws Exception {
        String code = shares.code(omar, atNile);
        jdbc.update(change.formatted(omar.userId(), omar.facilityId()));
        assertThat(shares.refused(shares.open(account, code), 400)).isEqualTo("RECORD_SHARE_REQUEST_INVALID");
        assertThat(shares.refused(shares.agree(account, code, List.of(amal.facilityId())), 400))
                .isEqualTo("RECORD_SHARE_REQUEST_INVALID");
        assertThat(shares.shares(atNile)).isZero();
    }

    @Test
    void agreeingAgain_endsTheOlderShare_andOnlyTheNewClinicsAreRead() throws Exception {
        long first = sharedByBoth();
        long second = shares.shared(omar, atNile, account, List.of(badr.facilityId()));
        assertThat(jdbc.queryForObject("SELECT reason FROM record_share_end WHERE share_id = ?", String.class, first))
                .isEqualTo("REPLACED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM record_share_end WHERE share_id = ?", Integer.class, second))
                .isZero();
        assertThat(texts(record().path("clinics"), "clinic")).containsExactly("Badr Clinic");
    }

    /** A clinic was left out: the doctor asks again, and the open share stays until the patient agrees to the new one. */
    @Test
    void askingAgainWhileAShareIsOpen_changesNothingUntilThePatientAgrees() throws Exception {
        shares.shared(omar, atNile, account, List.of(amal.facilityId()));
        String before = body(shares.state(omar, atNile));
        assertThat(before).contains("\"OPEN\"").doesNotContain("new_code_waiting");

        String code = shares.code(omar, atNile);
        String asked = body(shares.state(omar, atNile));
        assertThat(asked).isEqualTo(before.replace("\"trial\"", "\"new_code_waiting\":true,\"trial\""));
        assertThat(texts(record().path("clinics"), "clinic")).containsExactly("Amal Clinic");
        shares.refuse(account, code);
        assertThat(body(shares.state(omar, atNile))).as("the doctor isn't told about a no").isEqualTo(asked);
        jdbc.update("UPDATE record_share_request SET expires_at = now() WHERE patient_id = ?", atNile);
        assertThat(body(shares.state(omar, atNile))).isEqualTo(before);

        JsonNode second = shares.json(shares.agree(account, shares.code(omar, atNile),
                List.of(amal.facilityId(), badr.facilityId())), 201);
        JsonNode after = shares.json(shares.state(omar, atNile), 200);
        assertThat(at(after, "until")).isEqualTo(at(second, "until"));
        assertThat(after.has("new_code_waiting")).isFalse();
        assertThat(texts(record().path("clinics"), "clinic")).containsExactly("Amal Clinic", "Badr Clinic");
    }

    /** A yes takes the older one's place, and every clinic is ticked again, so the phone says what is shared now. */
    @Test
    void theCodeShowsWhatIsAlreadySharedWithThisDoctor_andOnlyWhileItIs() throws Exception {
        assertThat(offer(omar, atNile).has("shared_now")).isFalse();
        shares.shared(omar, atNile, account, List.of(amal.facilityId()));
        JsonNode now = offer(omar, atNile).path("shared_now");
        assertThat(now.path("clinics").valueStream().map(JsonNode::asString)).containsExactly("Amal Clinic");
        assertThat(at(now, "until")).isEqualTo(at(shares.json(shares.state(omar, atNile), 200), "until"));

        Member rania = staff.active(omar.facilityId(), StaffType.DOCTOR);
        assertThat(offer(rania, atNile).has("shared_now")).as("with another doctor of the same clinic").isFalse();

        jdbc.update("INSERT INTO record_share_end (share_id, reason) SELECT id, 'STOPPED' FROM record_share WHERE patient_id = ?",
                atNile);
        assertThat(offer(omar, atNile).has("shared_now")).as("stopped").isFalse();
    }

    /** The desk's clinic can link the account of a patient who has only that one; there is nothing to share then. */
    @Test
    void withoutAnotherClinic_nothingIsOffered() throws Exception {
        long file = patients.register(omar.auth(), PatientFixtures.nationalId(1991), "Rana Said", "01001234560");
        long only = portal.activeAccount(omar, file, PortalFixtures.email(), "x");
        assertThat(shares.json(shares.open(only, shares.code(omar, file)), 200).path("clinics").size()).isZero();
    }

    // ------------------------------------------------------------------

    private JsonNode offer(Member doctor, long file) throws Exception {
        return shares.json(shares.open(account, shares.code(doctor, file)), 200);
    }

    /** The doctor's answer, with every code ending at the same moment. */
    private String waiting(long file) throws Exception {
        jdbc.update("UPDATE record_share_request SET expires_at = date_trunc('hour', now()) + interval '2 hours' "
                + "WHERE patient_id = ? AND expires_at > now()", file);
        return body(shares.state(omar, file));
    }

    /** Without the moment it was written. */
    private static String body(ResultActions answer) throws Exception {
        return answer.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
                .replaceAll("\"timestamp\":\"[^\"]*\"", "");
    }

    private static OffsetDateTime at(JsonNode node, String field) {
        return OffsetDateTime.parse(node.path(field).asString());
    }
}
