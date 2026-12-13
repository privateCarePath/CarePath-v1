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

class NursingFlowIT extends IntegrationTestBase {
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
    private UUID ward;
    private UUID admission;
    private UUID otherAdmission;
    private Cookie doctor;
    private Cookie nurse;
    private Cookie nurse2;
    private Cookie reception;
    private Cookie lab;

    @BeforeEach
    void seed() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 8);
        UUID a = hospitals.create("A " + s).getId();
        UUID b = hospitals.create("B " + s).getId();
        UUID doc = user(a, "doc-" + s, Department.DOCTOR);
        user(a, "nurse-" + s, Department.NURSE);
        user(a, "nurse2-" + s, Department.NURSE);
        user(a, "rec-" + s, Department.RECEPTION);
        user(a, "lab-" + s, Department.LAB);
        UUID docB = user(b, "doc-b-" + s, Department.DOCTOR);
        Ward w = wards.save(new Ward(a, "باطنة", "3"));
        ward = w.getId();
        admission = admit(a, w, doc, "P-" + s);
        otherAdmission = admit(b, wards.save(new Ward(b, "جراحة", "2")), docB, "Q-" + s);
        doctor = login("doc-" + s);
        nurse = login("nurse-" + s);
        nurse2 = login("nurse2-" + s);
        reception = login("rec-" + s);
        lab = login("lab-" + s);
    }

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

    private String body(ResultActions r) throws Exception {
        return r.andReturn().getResponse().getContentAsString();
    }

    private String prescribe(String frequency) throws Exception {
        return JsonPath.read(body(postJson(doctor, "/api/v1/admissions/" + admission + "/prescriptions",
                "{\"drugName\":\"Paracetamol\",\"dose\":\"1 جم\",\"route\":\"IV\",\"frequencyCode\":\"" + frequency + "\"}")
                .andExpect(status().isCreated())), "$.id");
    }

    /** The first dose is due at the hour of prescribing, which is always inside the current shift. */
    private String firstDoseTime(String rx) throws Exception {
        List<String> times = JsonPath.read(body(mvc.perform(get("/api/v1/wards/" + ward + "/mar").cookie(nurse)).andExpect(status().isOk())),
                "$.patients[0].doses[?(@.prescriptionId == '" + rx + "')].scheduledAt");
        assertThat(times).isNotEmpty();
        return times.get(0);
    }

    @Test
    void nurseGivesTheDueDoseOnceAndCanCorrectItWithinTheHour() throws Exception {
        String rx = prescribe("Q4H");
        String at = firstDoseTime(rx);
        String mar = body(mvc.perform(get("/api/v1/wards/" + ward + "/mar").cookie(nurse)));
        assertThat((List<String>) JsonPath.read(mar, "$.patients[0].doses[?(@.scheduledAt == '" + at + "')].state")).containsExactly("DUE");

        String record = JsonPath.read(body(postJson(nurse, "/api/v1/prescriptions/" + rx + "/doses",
                "{\"scheduledAt\":\"" + at + "\",\"status\":\"GIVEN\"}").andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("GIVEN"))), "$.recordId");
        postJson(nurse2, "/api/v1/prescriptions/" + rx + "/doses", "{\"scheduledAt\":\"" + at + "\",\"status\":\"GIVEN\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DOSE_RECORDED"));

        // Only the nurse who recorded it may withdraw it.
        postJson(nurse2, "/api/v1/doses/" + record + "/void", "{\"reason\":\"مش أنا\"}").andExpect(status().isConflict());
        postJson(nurse, "/api/v1/doses/" + record + "/void", "{\"reason\":\"اتسجلت لمريض غلط\"}").andExpect(status().isNoContent());
        postJson(nurse, "/api/v1/prescriptions/" + rx + "/doses", "{\"scheduledAt\":\"" + at + "\",\"status\":\"SKIPPED\",\"reason\":\"المريض رفض\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("SKIPPED"));
    }

    @Test
    void skippingNeedsAReasonAndOnlyRealDoseTimesCount() throws Exception {
        String rx = prescribe("Q6H");
        String at = firstDoseTime(rx);
        postJson(nurse, "/api/v1/prescriptions/" + rx + "/doses", "{\"scheduledAt\":\"" + at + "\",\"status\":\"SKIPPED\"}")
                .andExpect(status().isUnprocessableEntity());
        String wrong = java.time.Instant.parse(at).plusSeconds(1800).toString();
        postJson(nurse, "/api/v1/prescriptions/" + rx + "/doses", "{\"scheduledAt\":\"" + wrong + "\",\"status\":\"GIVEN\"}")
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fields.scheduledAt").exists());
        String tooEarly = java.time.Instant.parse(at).plusSeconds(6 * 3600 * 2).toString();
        postJson(nurse, "/api/v1/prescriptions/" + rx + "/doses", "{\"scheduledAt\":\"" + tooEarly + "\",\"status\":\"GIVEN\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOO_EARLY"));
    }

    @Test
    void prnDosesAreRecordedWhenGiven() throws Exception {
        String rx = prescribe("PRN");
        postJson(nurse, "/api/v1/prescriptions/" + rx + "/doses", "{\"status\":\"GIVEN\"}").andExpect(status().isCreated());
        String mar = body(mvc.perform(get("/api/v1/wards/" + ward + "/mar").cookie(nurse)));
        assertThat((List<Object>) JsonPath.read(mar, "$.patients[0].prn[0].givenThisShift")).hasSize(1);
    }

    @Test
    void doctorsSeeTheRoundButOnlyNursesRecordDoses() throws Exception {
        String rx = prescribe("Q8H");
        String at = firstDoseTime(rx);
        mvc.perform(get("/api/v1/wards/" + ward + "/mar").cookie(doctor)).andExpect(status().isOk());
        postJson(doctor, "/api/v1/prescriptions/" + rx + "/doses", "{\"scheduledAt\":\"" + at + "\",\"status\":\"GIVEN\"}")
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/wards/" + ward + "/mar").cookie(lab)).andExpect(status().isForbidden());
    }

    @Test
    void vitalsAreFlaggedAndImpossibleValuesRejected() throws Exception {
        postJson(nurse, "/api/v1/admissions/" + admission + "/vitals",
                "{\"temperature\":38.6,\"pulse\":118,\"bpSystolic\":120,\"bpDiastolic\":80,\"spo2\":97}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.flags.temperature").value("HIGH"))
                .andExpect(jsonPath("$.flags.pulse").value("HIGH"))
                .andExpect(jsonPath("$.flags.spo2").doesNotExist());
        postJson(nurse, "/api/v1/admissions/" + admission + "/vitals", "{\"temperature\":60}").andExpect(status().isUnprocessableEntity());
        postJson(nurse, "/api/v1/admissions/" + admission + "/vitals", "{\"bpSystolic\":120}").andExpect(status().isUnprocessableEntity());
        postJson(reception, "/api/v1/admissions/" + admission + "/vitals", "{\"pulse\":80}").andExpect(status().isCreated());
        postJson(lab, "/api/v1/admissions/" + admission + "/vitals", "{\"pulse\":80}").andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admissions/" + admission + "/vitals").cookie(doctor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void fluidBalanceAddsUpForTheDay() throws Exception {
        postJson(nurse, "/api/v1/admissions/" + admission + "/fluids", "{\"direction\":\"INTAKE\",\"kind\":\"IV\",\"amountMl\":500}")
                .andExpect(status().isCreated());
        postJson(nurse, "/api/v1/admissions/" + admission + "/fluids", "{\"direction\":\"OUTPUT\",\"kind\":\"URINE\",\"amountMl\":300}")
                .andExpect(status().isCreated());
        postJson(nurse, "/api/v1/admissions/" + admission + "/fluids", "{\"direction\":\"INTAKE\",\"kind\":\"URINE\",\"amountMl\":100}")
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/admissions/" + admission + "/fluids").cookie(nurse))
                .andExpect(jsonPath("$.intakeMl").value(500))
                .andExpect(jsonPath("$.outputMl").value(300))
                .andExpect(jsonPath("$.balanceMl").value(200));
    }

    @Test
    void dietDecidesTheMealsAndNpoPatientsAreNotServed() throws Exception {
        String today = LocalDate.now(HospitalClock.ZONE).toString();
        postJson(doctor, "/api/v1/admissions/" + admission + "/diet", "{\"dietType\":\"DIABETIC\",\"note\":\"بدون سكر\"}").andExpect(status().isCreated());
        postJson(nurse, "/api/v1/admissions/" + admission + "/meals", "{\"date\":\"" + today + "\",\"meal\":\"LUNCH\",\"status\":\"DELIVERED\"}")
                .andExpect(status().isCreated());
        postJson(nurse, "/api/v1/admissions/" + admission + "/meals", "{\"date\":\"" + today + "\",\"meal\":\"LUNCH\",\"status\":\"REFUSED\"}")
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/wards/" + ward + "/meals").cookie(nurse))
                .andExpect(jsonPath("$.patients[0].diet.dietType").value("DIABETIC"))
                .andExpect(jsonPath("$.patients[0].meals.LUNCH.status").value("DELIVERED"));

        postJson(nurse, "/api/v1/admissions/" + admission + "/diet", "{\"dietType\":\"NPO\",\"note\":\"عملية بكرة الصبح\"}").andExpect(status().isCreated());
        postJson(nurse, "/api/v1/admissions/" + admission + "/meals", "{\"date\":\"" + today + "\",\"meal\":\"DINNER\",\"status\":\"DELIVERED\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PATIENT_NPO"));
    }

    @Test
    void nursingNotesAndTenantIsolation() throws Exception {
        postJson(nurse, "/api/v1/admissions/" + admission + "/nursing-notes", "{\"note\":\"نامت كويس، مفيش شكوى\"}").andExpect(status().isCreated());
        mvc.perform(get("/api/v1/admissions/" + admission + "/nursing-notes").cookie(doctor))
                .andExpect(jsonPath("$[0].author").value("اسم nurse-" + s));
        postJson(nurse, "/api/v1/admissions/" + otherAdmission + "/vitals", "{\"pulse\":80}").andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/admissions/" + otherAdmission + "/fluids").cookie(nurse)).andExpect(status().isNotFound());
    }
}
