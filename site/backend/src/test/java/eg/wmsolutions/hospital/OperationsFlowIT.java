package eg.wmsolutions.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionRepository;
import eg.wmsolutions.hospital.adt.Bed;
import eg.wmsolutions.hospital.adt.BedRepository;
import eg.wmsolutions.hospital.adt.BedStatus;
import eg.wmsolutions.hospital.adt.PayerType;
import eg.wmsolutions.hospital.adt.Ward;
import eg.wmsolutions.hospital.adt.WardRepository;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.identity.AppUser;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.HospitalService;
import eg.wmsolutions.hospital.patients.Gender;
import eg.wmsolutions.hospital.patients.Patient;
import eg.wmsolutions.hospital.patients.PatientRepository;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

class OperationsFlowIT extends IntegrationTestBase {
    private static final String PASSWORD = "Strong-Pass-123"; // gitleaks:allow (test-only password)

    @Autowired MockMvc mvc;
    @Autowired HospitalService hospitals;
    @Autowired AppUserRepository users;
    @Autowired WardRepository wards;
    @Autowired BedRepository beds;
    @Autowired PatientRepository patients;
    @Autowired AdmissionRepository admissions;
    @Autowired PasswordEncoder encoder;

    private UUID user(UUID hospital, String username, Department d) {
        AppUser u = new AppUser(hospital, username, "اسم " + username, EnumSet.of(d));
        u.setPasswordHash(encoder.encode(PASSWORD));
        return users.save(u).getId();
    }

    private UUID admit(UUID hospital, Ward w, UUID by, String code) {
        Bed bed = beds.save(new Bed(hospital, w.getId(), code, "FIRST", BedStatus.OCCUPIED));
        Patient p = patients.save(new Patient(hospital, code, "مريض " + code, null, null, Gender.FEMALE, null, by));
        return admissions.save(new Admission(hospital, "A-" + code, p.getId(), bed.getId(), "د. سامي", "ألم", PayerType.CASH, null, by,
                null, null)).getId();
    }

    private Cookie login(String username) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isNoContent()).andReturn();
        for (Cookie c : r.getResponse().getCookies()) {
            if (c.getName().equals("cp_at")) {
                return c;
            }
        }
        throw new AssertionError("no access cookie");
    }

    private ResultActions postJson(Cookie who, String path, String json) throws Exception {
        return mvc.perform(post(path).with(csrf()).cookie(who).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String getJson(Cookie who, String path) throws Exception {
        return mvc.perform(get(path).cookie(who)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private String body(ResultActions r) throws Exception {
        return r.andReturn().getResponse().getContentAsString();
    }

    private static BigDecimal dec(Object v) {
        return new BigDecimal(v.toString());
    }

    private String s;
    private UUID admission;
    private UUID other;
    private UUID otherHospitalAdmission;
    private Cookie doctor;
    private Cookie nurse;
    private Cookie reception;
    private Cookie finance;
    private Cookie doctorB;
    private String room1;
    private String room2;
    private String hernia;
    private final String tomorrow = LocalDate.now(HospitalClock.ZONE).plusDays(1).toString();

    @BeforeEach
    void seed() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 8);
        UUID a = hospitals.create("A " + s).getId();
        UUID b = hospitals.create("B " + s).getId();
        UUID doc = user(a, "doc-" + s, Department.DOCTOR);
        user(a, "nurse-" + s, Department.NURSE);
        user(a, "rec-" + s, Department.RECEPTION);
        user(a, "fin-" + s, Department.FINANCE);
        UUID docB = user(b, "docb-" + s, Department.DOCTOR);
        Ward w = wards.save(new Ward(a, "جراحة", "2"));
        admission = admit(a, w, doc, "P-" + s);
        other = admit(a, w, doc, "R-" + s);
        otherHospitalAdmission = admit(b, wards.save(new Ward(b, "جراحة", "2")), docB, "Q-" + s);
        doctor = login("doc-" + s);
        nurse = login("nurse-" + s);
        reception = login("rec-" + s);
        finance = login("fin-" + s);
        doctorB = login("docb-" + s);
        List<String> rooms = JsonPath.read(getJson(doctor, "/api/v1/operations/rooms"), "$[*].id");
        room1 = rooms.get(0);
        room2 = rooms.get(1);
        hernia = ((List<String>) JsonPath.read(getJson(doctor, "/api/v1/operations/procedures"), "$[?(@.code == 'HERNIA')].id")).get(0);
    }

    private String booking(UUID adm, String room, String time, int minutes, boolean consents) {
        return "{\"admissionId\":\"" + adm + "\",\"procedureId\":\"" + hernia + "\",\"roomId\":\"" + room + "\",\"surgeon\":\"د. كريم\","
                + "\"anesthetist\":\"د. نادية\",\"startsAt\":\"" + tomorrow + "T" + time + "\",\"minutes\":" + minutes
                + ",\"surgeryConsent\":" + consents + ",\"anesthesiaConsent\":" + consents + "}";
    }

    private String book(UUID adm, String room, String time, int minutes, boolean consents) throws Exception {
        return JsonPath.read(body(postJson(doctor, "/api/v1/operations", booking(adm, room, time, minutes, consents)).andExpect(status().isCreated())), "$.id");
    }

    @Test
    void aRoomAndAPatientCannotBeBookedTwiceAtTheSameTime() throws Exception {
        String key = UUID.randomUUID().toString();
        String first = JsonPath.read(body(mvc.perform(post("/api/v1/operations").with(csrf()).cookie(doctor).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(booking(admission, room1, "10:00", 120, false))).andExpect(status().isCreated())), "$.id");
        String again = JsonPath.read(body(mvc.perform(post("/api/v1/operations").with(csrf()).cookie(doctor).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(booking(admission, room1, "10:00", 120, false)))), "$.id");
        assertThat(again).isEqualTo(first);

        postJson(doctor, "/api/v1/operations", booking(other, room1, "11:00", 60, false))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROOM_BUSY"));
        postJson(doctor, "/api/v1/operations", booking(admission, room2, "11:30", 60, false))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PATIENT_BUSY"));
        book(other, room1, "12:00", 60, false); // right after: free
        postJson(nurse, "/api/v1/operations", booking(other, room2, "15:00", 60, false)).andExpect(status().isForbidden());

        String day = getJson(reception, "/api/v1/operations?date=" + tomorrow);
        assertThat((List<String>) JsonPath.read(day, "$[*].id")).hasSize(2).contains(first);
        postJson(doctor, "/api/v1/operations", booking(other, room2, "08:00", 10, false)).andExpect(status().isUnprocessableEntity());
        String yesterday = LocalDate.now(HospitalClock.ZONE).minusDays(1).toString();
        postJson(doctor, "/api/v1/operations", booking(other, room2, "08:00", 60, false).replace(tomorrow, yesterday))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fields.startsAt").exists());
        // Another hospital's patient is unknown here.
        postJson(doctorB, "/api/v1/operations", booking(admission, room1, "16:00", 60, false)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/operations/" + first).cookie(doctorB)).andExpect(status().isNotFound());
    }

    @Test
    void startNeedsBothConsentsAndFinishingChargesTheProcedure() throws Exception {
        String id = book(admission, room1, "09:00", 60, false);
        postJson(doctor, "/api/v1/operations/" + id + "/start", "{}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONSENT_MISSING"));
        postJson(doctor, "/api/v1/operations/" + id + "/consents", "{\"surgeryConsent\":true,\"anesthesiaConsent\":true}").andExpect(status().isOk());
        postJson(doctor, "/api/v1/operations/" + id + "/reports", "{\"preDiagnosis\":\"فتق\",\"postDiagnosis\":\"فتق\",\"steps\":\"x\"}")
                .andExpect(status().isConflict());
        postJson(doctor, "/api/v1/operations/" + id + "/start", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_PROGRESS"));
        postJson(doctor, "/api/v1/operations/" + id + "/finish", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE"));
        postJson(doctor, "/api/v1/operations/" + id + "/finish", "{}").andExpect(status().isConflict());

        String account = getJson(finance, "/api/v1/admissions/" + admission + "/account");
        List<Object> amounts = JsonPath.read(account, "$.charges[?(@.kind == 'SURGERY')].amount");
        assertThat(amounts).hasSize(1);
        assertThat(dec(amounts.get(0))).isEqualByComparingTo("9000");

        postJson(doctor, "/api/v1/operations/" + id + "/reports", "{\"preDiagnosis\":\"فتق إربي أيمن\",\"postDiagnosis\":\"فتق إربي أيمن\","
                + "\"steps\":\"إصلاح بالشبكة\"}").andExpect(status().isCreated());
        String detail = body(postJson(doctor, "/api/v1/operations/" + id + "/reports", "{\"preDiagnosis\":\"فتق إربي أيمن\","
                + "\"postDiagnosis\":\"فتق إربي أيمن مختنق\",\"steps\":\"إصلاح بالشبكة\",\"complications\":\"لا يوجد\"}").andExpect(status().isCreated()));
        assertThat((List<Integer>) JsonPath.read(detail, "$.reports[*].versionNo")).containsExactly(2, 1);
        assertThat((Boolean) JsonPath.read(detail, "$.surgery.hasReport")).isTrue();
        postJson(nurse, "/api/v1/operations/" + id + "/reports", "{\"preDiagnosis\":\"a\",\"postDiagnosis\":\"b\",\"steps\":\"c\"}")
                .andExpect(status().isForbidden());
    }

    @Test
    void postponingFreesTheSlotAndKeepsTheHistory() throws Exception {
        String id = book(admission, room1, "10:00", 60, true);
        String checklist = getJson(reception, "/api/v1/admissions/" + admission + "/discharge-checklist");
        assertThat((List<Boolean>) JsonPath.read(checklist, "$.items[?(@.key == 'SURGERY')].done")).containsExactly(false);

        String moved = body(postJson(doctor, "/api/v1/operations/" + id + "/postpone",
                "{\"reason\":\"المريض عنده حرارة\",\"newStartsAt\":\"" + tomorrow + "T14:00\"}").andExpect(status().isOk()));
        assertThat((String) JsonPath.read(moved, "$.status")).isEqualTo("POSTPONED");
        assertThat((String) JsonPath.read(moved, "$.rescheduledTo")).isNotNull();
        book(other, room1, "10:00", 60, false); // the old slot is free again

        String postponed = getJson(doctor, "/api/v1/operations/postponed");
        assertThat((List<String>) JsonPath.read(postponed, "$[?(@.id == '" + id + "')].postponeReason")).containsExactly("المريض عنده حرارة");
        String day = getJson(doctor, "/api/v1/operations?date=" + tomorrow);
        assertThat((List<String>) JsonPath.read(day, "$[?(@.admissionId == '" + admission + "')].status")).containsExactly("SCHEDULED");
        postJson(doctor, "/api/v1/operations/" + id + "/postpone", "{\"reason\":\"تاني\"}").andExpect(status().isConflict());
    }
}
