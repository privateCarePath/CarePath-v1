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
import eg.wmsolutions.hospital.identity.AppUser;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.HospitalService;
import eg.wmsolutions.hospital.patients.Gender;
import eg.wmsolutions.hospital.patients.Patient;
import eg.wmsolutions.hospital.patients.PatientRepository;
import jakarta.servlet.http.Cookie;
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

class ClinicalFlowIT extends IntegrationTestBase {
    private static final String PASSWORD = "Strong-Pass-123"; // gitleaks:allow (test-only password)

    @Autowired MockMvc mvc;
    @Autowired HospitalService hospitals;
    @Autowired AppUserRepository users;
    @Autowired WardRepository wards;
    @Autowired BedRepository beds;
    @Autowired PatientRepository patients;
    @Autowired AdmissionRepository admissions;
    @Autowired PasswordEncoder encoder;

    private String s;
    private UUID admission;
    private UUID otherAdmission;
    private Cookie doctor;
    private Cookie nurse;
    private Cookie lab;

    @BeforeEach
    void seed() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 8);
        UUID a = hospitals.create("A " + s).getId();
        UUID b = hospitals.create("B " + s).getId();
        UUID doc = user(a, "doc-" + s, Department.DOCTOR);
        user(a, "nurse-" + s, Department.NURSE);
        user(a, "lab-" + s, Department.LAB);
        UUID docB = user(b, "doc-b-" + s, Department.DOCTOR);
        admission = admit(a, doc, "P-" + s);
        otherAdmission = admit(b, docB, "Q-" + s);
        doctor = login("doc-" + s);
        nurse = login("nurse-" + s);
        lab = login("lab-" + s);
    }

    private UUID user(UUID hospital, String username, Department d) {
        AppUser u = new AppUser(hospital, username, "اسم " + username, EnumSet.of(d));
        u.setPasswordHash(encoder.encode(PASSWORD));
        return users.save(u).getId();
    }

    private UUID admit(UUID hospital, UUID by, String code) {
        Ward w = wards.save(new Ward(hospital, "جراحة", "2"));
        Bed bed = beds.save(new Bed(hospital, w.getId(), code, "FIRST", BedStatus.OCCUPIED));
        Patient p = patients.save(new Patient(hospital, code, "مريض " + code, null, null, Gender.MALE, null, by));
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

    private String body(ResultActions r) throws Exception {
        return r.andReturn().getResponse().getContentAsString();
    }

    private String serviceId(String code) throws Exception {
        List<String> ids = JsonPath.read(body(mvc.perform(get("/api/v1/catalog/services").param("q", code).cookie(doctor))),
                "$[?(@.code == '" + code + "')].id");
        return ids.get(0);
    }

    private String orderCbc() throws Exception {
        String json = body(postJson(doctor, "/api/v1/admissions/" + admission + "/orders",
                "{\"serviceIds\":[\"" + serviceId("CBC") + "\"],\"priority\":\"URGENT\"}").andExpect(status().isCreated()));
        return JsonPath.read(json, "$[0].id");
    }

    @Test
    void newHospitalsGetTheDefaultCatalog() throws Exception {
        mvc.perform(get("/api/v1/catalog/services").param("category", "LAB").cookie(doctor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'CBC')].parameters[0].name").value(org.hamcrest.Matchers.hasItem("Hb")));
    }

    @Test
    void fullCycleFromOrderToAcknowledgedResult() throws Exception {
        String order = orderCbc();

        // Lab sees it in the queue, receives the sample, enters values.
        assertThat(body(mvc.perform(get("/api/v1/orders/queue").param("category", "LAB").cookie(lab)).andExpect(status().isOk())))
                .contains(order).contains("مريض P-" + s);
        postJson(lab, "/api/v1/orders/" + order + "/sample-received", "{}").andExpect(jsonPath("$.status").value("COLLECTED"));
        String catalog = body(mvc.perform(get("/api/v1/catalog/services").param("q", "CBC").cookie(lab)));
        List<String> paramIds = JsonPath.read(catalog, "$[?(@.code == 'CBC')].parameters[*].id");
        postJson(lab, "/api/v1/orders/" + order + "/results",
                "{\"values\":[{\"parameterId\":\"" + paramIds.get(0) + "\",\"value\":\"٩٫١\"},{\"parameterId\":\"" + paramIds.get(1)
                        + "\",\"value\":\"7\"}],\"comment\":\"أنيميا\",\"critical\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESULTED"))
                .andExpect(jsonPath("$.results[0].value").value("9.1"))
                .andExpect(jsonPath("$.results[0].flag").value("LOW"));

        // Not approved yet: the doctor sees the order but not the values.
        mvc.perform(get("/api/v1/admissions/" + admission + "/orders").cookie(doctor))
                .andExpect(jsonPath("$[0].status").value("RESULTED"))
                .andExpect(jsonPath("$[0].results").isEmpty())
                .andExpect(jsonPath("$[0].comment").doesNotExist());

        postJson(lab, "/api/v1/orders/" + order + "/results/approve", "{}").andExpect(jsonPath("$.status").value("FINAL"));

        mvc.perform(get("/api/v1/admissions/" + admission + "/orders").cookie(doctor))
                .andExpect(jsonPath("$[0].results[0].flag").value("LOW"))
                .andExpect(jsonPath("$[0].comment").value("أنيميا"));
        assertThat(body(mvc.perform(get("/api/v1/results/unacknowledged").cookie(doctor)))).contains(order);
        postJson(doctor, "/api/v1/orders/" + order + "/acknowledge", "{}").andExpect(status().isOk());
        assertThat(body(mvc.perform(get("/api/v1/results/unacknowledged").cookie(doctor)))).doesNotContain(order);
    }

    @Test
    void eachDepartmentDoesOnlyItsPart() throws Exception {
        String cbc = serviceId("CBC");
        postJson(nurse, "/api/v1/admissions/" + admission + "/orders", "{\"serviceIds\":[\"" + cbc + "\"],\"priority\":\"ROUTINE\"}")
                .andExpect(status().isForbidden());
        String order = orderCbc();
        postJson(doctor, "/api/v1/orders/" + order + "/sample-received", "{}").andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/orders/queue").param("category", "LAB").cookie(doctor)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admissions/" + admission + "/orders").cookie(nurse)).andExpect(status().isOk());
        postJson(lab, "/api/v1/admissions/" + admission + "/rounds", "{\"note\":\"x\"}").andExpect(status().isForbidden());
    }

    @Test
    void cancelOnlyBeforeTheSampleArrives() throws Exception {
        String first = orderCbc();
        postJson(doctor, "/api/v1/orders/" + first + "/cancel", "{\"reason\":\"اتطلب بالغلط\"}").andExpect(jsonPath("$.status").value("CANCELLED"));
        String second = orderCbc();
        postJson(lab, "/api/v1/orders/" + second + "/sample-received", "{}").andExpect(status().isOk());
        postJson(doctor, "/api/v1/orders/" + second + "/cancel", "{\"reason\":\"مش محتاجه\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_STATE"));
    }

    @Test
    void approvedResultsCannotBeChanged() throws Exception {
        String order = orderCbc();
        postJson(lab, "/api/v1/orders/" + order + "/sample-received", "{}");
        postJson(lab, "/api/v1/orders/" + order + "/results", "{\"comment\":\"طبيعي\"}").andExpect(status().isOk());
        postJson(lab, "/api/v1/orders/" + order + "/results/approve", "{}").andExpect(status().isOk());
        postJson(lab, "/api/v1/orders/" + order + "/results", "{\"comment\":\"تعديل\"}").andExpect(status().isConflict());
    }

    @Test
    void sameIdempotencyKeyOrdersOnce() throws Exception {
        String cbc = serviceId("CBC");
        String key = UUID.randomUUID().toString();
        String json = "{\"serviceIds\":[\"" + cbc + "\"],\"priority\":\"ROUTINE\"}";
        String first = body(mvc.perform(post("/api/v1/admissions/" + admission + "/orders").with(csrf()).cookie(doctor)
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(json)));
        String again = body(mvc.perform(post("/api/v1/admissions/" + admission + "/orders").with(csrf()).cookie(doctor)
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(json)));
        assertThat((String) JsonPath.read(again, "$[0].id")).isEqualTo(JsonPath.read(first, "$[0].id"));
        List<Object> all = JsonPath.read(body(mvc.perform(get("/api/v1/admissions/" + admission + "/orders").cookie(doctor))), "$");
        assertThat(all).hasSize(1);
    }

    @Test
    void roundNotesAndPrescriptions() throws Exception {
        postJson(doctor, "/api/v1/admissions/" + admission + "/rounds", "{\"note\":\"المريض أحسن\",\"plan\":\"متابعة السوائل\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.author").value("اسم doc-" + s));
        mvc.perform(get("/api/v1/admissions/" + admission + "/rounds").cookie(nurse))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].note").value("المريض أحسن"));
        postJson(nurse, "/api/v1/admissions/" + admission + "/rounds", "{\"note\":\"x\"}").andExpect(status().isForbidden());

        String rx = JsonPath.read(body(postJson(doctor, "/api/v1/admissions/" + admission + "/prescriptions",
                "{\"drugName\":\"Ceftriaxone\",\"dose\":\"١ جم\",\"route\":\"IV\",\"frequency\":\"كل 12 ساعة\",\"durationDays\":5}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.dose").value("1 جم"))), "$.id");
        postJson(doctor, "/api/v1/prescriptions/" + rx + "/stop", "{\"reason\":\"خلص الكورس\"}").andExpect(jsonPath("$.status").value("STOPPED"));
        postJson(doctor, "/api/v1/prescriptions/" + rx + "/stop", "{\"reason\":\"تاني\"}").andExpect(status().isConflict());
    }

    @Test
    void anotherHospitalsAdmissionIsNotFound() throws Exception {
        String cbc = serviceId("CBC");
        postJson(doctor, "/api/v1/admissions/" + otherAdmission + "/orders", "{\"serviceIds\":[\"" + cbc + "\"],\"priority\":\"ROUTINE\"}")
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/admissions/" + otherAdmission + "/rounds").cookie(doctor)).andExpect(status().isNotFound());
    }
}
