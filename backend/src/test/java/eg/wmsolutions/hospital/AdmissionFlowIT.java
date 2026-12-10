package eg.wmsolutions.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eg.wmsolutions.hospital.adt.Bed;
import eg.wmsolutions.hospital.adt.BedRepository;
import eg.wmsolutions.hospital.adt.BedStatus;
import eg.wmsolutions.hospital.adt.Ward;
import eg.wmsolutions.hospital.adt.WardRepository;
import eg.wmsolutions.hospital.identity.AppUser;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.HospitalService;
import jakarta.servlet.http.Cookie;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

class AdmissionFlowIT extends IntegrationTestBase {
    private static final String PASSWORD = "Strong-Pass-123"; // gitleaks:allow (test-only password)

    @Autowired MockMvc mvc;
    @Autowired HospitalService hospitals;
    @Autowired AppUserRepository users;
    @Autowired WardRepository wards;
    @Autowired BedRepository beds;
    @Autowired PasswordEncoder encoder;

    private String s;
    private UUID bed1;
    private UUID bed2;
    private UUID bed3;
    private Cookie reception;

    @BeforeEach
    void seed() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 8);
        UUID a = hospitals.create("A " + s).getId();
        UUID b = hospitals.create("B " + s).getId();
        user(a, "rec-" + s, Department.RECEPTION);
        user(a, "nurse-" + s, Department.NURSE);
        user(a, "opd-" + s, Department.OUTPATIENT);
        user(b, "rec-b-" + s, Department.RECEPTION);
        Ward w = wards.save(new Ward(a, "جراحة", "2"));
        bed1 = beds.save(new Bed(a, w.getId(), "1-" + s, "FIRST", BedStatus.FREE)).getId();
        bed2 = beds.save(new Bed(a, w.getId(), "2-" + s, "FIRST", BedStatus.FREE)).getId();
        bed3 = beds.save(new Bed(a, w.getId(), "3-" + s, "FIRST", BedStatus.CLEANING)).getId();
        reception = login("rec-" + s);
    }

    private void user(UUID hospital, String username, Department d) {
        AppUser u = new AppUser(hospital, username, username, EnumSet.of(d));
        u.setPasswordHash(encoder.encode(PASSWORD));
        users.save(u);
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

    private String newPatient(Cookie who, String name) throws Exception {
        String body = postJson(who, "/api/v1/patients", "{\"fullName\":\"" + name + "\",\"gender\":\"MALE\",\"phone\":\"01012345678\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String admitJson(String patientId, UUID bed) {
        return "{\"patientId\":\"" + patientId + "\",\"bedId\":\"" + bed + "\",\"attendingDoctor\":\"د. سامي\","
                + "\"reason\":\"ألم في البطن\",\"payerType\":\"CASH\"}";
    }

    @Test
    void admitMarksTheBedOccupiedAndShowsThePatientOnTheBoard() throws Exception {
        String patient = newPatient(reception, "محمد علي " + s);
        postJson(reception, "/api/v1/admissions", admitJson(patient, bed1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.admissionNo").exists())
                .andExpect(jsonPath("$.bed.code").value("1-" + s));
        String board = mvc.perform(get("/api/v1/wards").cookie(reception)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(board).contains("محمد علي " + s).contains("OCCUPIED");
    }

    @Test
    void oneBedOnePatient() throws Exception {
        String p1 = newPatient(reception, "أحمد " + s);
        String p2 = newPatient(reception, "كريم " + s);
        postJson(reception, "/api/v1/admissions", admitJson(p1, bed1)).andExpect(status().isCreated());
        postJson(reception, "/api/v1/admissions", admitJson(p2, bed1))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BED_NOT_FREE"));
        postJson(reception, "/api/v1/admissions", admitJson(p1, bed2))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PATIENT_ALREADY_ADMITTED"));
        postJson(reception, "/api/v1/admissions", admitJson(p2, bed3))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BED_NOT_FREE"));
    }

    @Test
    void sameIdempotencyKeyGivesTheSameAdmission() throws Exception {
        String p = newPatient(reception, "حسن " + s);
        String key = UUID.randomUUID().toString();
        String first = mvc.perform(post("/api/v1/admissions").with(csrf()).cookie(reception).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(admitJson(p, bed1))).andReturn().getResponse().getContentAsString();
        String again = mvc.perform(post("/api/v1/admissions").with(csrf()).cookie(reception).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(admitJson(p, bed1))).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(again, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
    }

    @Test
    void transferMovesThePatientAndSendsTheOldBedToCleaning() throws Exception {
        String p = newPatient(reception, "طارق " + s);
        String admission = JsonPath.read(postJson(reception, "/api/v1/admissions", admitJson(p, bed1))
                .andReturn().getResponse().getContentAsString(), "$.id");
        postJson(reception, "/api/v1/admissions/" + admission + "/transfers", "{\"bedId\":\"" + bed2 + "\",\"reason\":\"طلب المريض\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.bed.code").value("2-" + s));
        assertThat(beds.findById(bed1).orElseThrow().getStatus()).isEqualTo(BedStatus.CLEANING);
        assertThat(beds.findById(bed2).orElseThrow().getStatus()).isEqualTo(BedStatus.OCCUPIED);
        mvc.perform(get("/api/v1/admissions/" + admission).cookie(reception))
                .andExpect(jsonPath("$.transfers[0].from.code").value("1-" + s))
                .andExpect(jsonPath("$.transfers[0].reason").value("طلب المريض"));
    }

    @Test
    void anOccupiedBedCannotBeMarkedFreeByHand() throws Exception {
        String p = newPatient(reception, "سيد " + s);
        postJson(reception, "/api/v1/admissions", admitJson(p, bed1)).andExpect(status().isCreated());
        mvc.perform(patch("/api/v1/beds/" + bed1 + "/status").with(csrf()).cookie(reception)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"FREE\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BED_OCCUPIED"));
    }

    @Test
    void cancelWithinTheWindowFreesTheBedForCleaning() throws Exception {
        String p = newPatient(reception, "رامي " + s);
        String admission = JsonPath.read(postJson(reception, "/api/v1/admissions", admitJson(p, bed1))
                .andReturn().getResponse().getContentAsString(), "$.id");
        postJson(reception, "/api/v1/admissions/" + admission + "/cancel", "{\"reason\":\"اتسجل بالغلط\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(beds.findById(bed1).orElseThrow().getStatus()).isEqualTo(BedStatus.CLEANING);
    }

    @Test
    void nurseCanViewInpatientsButCannotAdmit() throws Exception {
        Cookie nurse = login("nurse-" + s);
        mvc.perform(get("/api/v1/admissions").cookie(nurse)).andExpect(status().isOk());
        postJson(nurse, "/api/v1/patients", "{\"fullName\":\"منى\",\"gender\":\"FEMALE\"}").andExpect(status().isForbidden());
    }

    @Test
    void clinicRequestReachesReceptionAndClosesOnAdmission() throws Exception {
        Cookie opd = login("opd-" + s);
        String p = newPatient(opd, "عادل " + s);
        String request = JsonPath.read(postJson(opd, "/api/v1/admission-requests",
                        "{\"patientId\":\"" + p + "\",\"reason\":\"اشتباه زايدة\",\"requestingDoctor\":\"د. هالة\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        postJson(opd, "/api/v1/admissions", admitJson(p, bed1)).andExpect(status().isForbidden());

        String pending = mvc.perform(get("/api/v1/admission-requests").cookie(reception)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(pending).contains(request);

        String withRequest = admitJson(p, bed1).replace("}", ",\"requestId\":\"" + request + "\"}");
        postJson(reception, "/api/v1/admissions", withRequest).andExpect(status().isCreated());
        String after = mvc.perform(get("/api/v1/admission-requests").cookie(reception)).andReturn().getResponse().getContentAsString();
        assertThat(after).doesNotContain(request);
    }

    @Test
    void anotherHospitalsPatientIsNotFound() throws Exception {
        Cookie other = login("rec-b-" + s);
        String foreign = newPatient(other, "غريب " + s);
        postJson(reception, "/api/v1/admissions", admitJson(foreign, bed1)).andExpect(status().isNotFound());
        String search = mvc.perform(get("/api/v1/patients").param("q", "غريب " + s).cookie(reception))
                .andReturn().getResponse().getContentAsString();
        assertThat(search).doesNotContain(foreign);
    }

    @Test
    void contractAdmissionNeedsTheContractName() throws Exception {
        String p = newPatient(reception, "نادر " + s);
        postJson(reception, "/api/v1/admissions", admitJson(p, bed1).replace("\"CASH\"", "\"CONTRACT\""))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fields.contractName").exists());
    }
}
