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
import java.math.BigDecimal;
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

class BillingFlowIT extends IntegrationTestBase {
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
    private UUID bed;
    private UUID otherAdmission;
    private Cookie doctor;
    private Cookie nurse;
    private Cookie lab;
    private Cookie reception;
    private Cookie finance;

    @BeforeEach
    void seed() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 8);
        UUID a = hospitals.create("A " + s).getId();
        UUID b = hospitals.create("B " + s).getId();
        UUID doc = user(a, "doc-" + s, Department.DOCTOR);
        user(a, "nurse-" + s, Department.NURSE);
        user(a, "lab-" + s, Department.LAB);
        user(a, "rec-" + s, Department.RECEPTION);
        user(a, "fin-" + s, Department.FINANCE);
        UUID docB = user(b, "doc-b-" + s, Department.DOCTOR);
        Ward w = wards.save(new Ward(a, "جراحة", "2"));
        bed = beds.save(new Bed(a, w.getId(), "P-" + s, "FIRST", BedStatus.OCCUPIED)).getId();
        Patient p = patients.save(new Patient(a, "P-" + s, "مريض " + s, null, null, Gender.MALE, null, doc));
        admission = admissions.save(new Admission(a, "A-P-" + s, p.getId(), bed, "د. سامي", "ألم", PayerType.CASH, null, doc, null, null)).getId();
        Ward wb = wards.save(new Ward(b, "باطنة", "3"));
        UUID bedB = beds.save(new Bed(b, wb.getId(), "Q-" + s, "FIRST", BedStatus.OCCUPIED)).getId();
        Patient pb = patients.save(new Patient(b, "Q-" + s, "غريب " + s, null, null, Gender.MALE, null, docB));
        otherAdmission = admissions.save(new Admission(b, "A-Q-" + s, pb.getId(), bedB, "د. سامي", "ألم", PayerType.CASH, null, docB, null, null)).getId();
        doctor = login("doc-" + s);
        nurse = login("nurse-" + s);
        lab = login("lab-" + s);
        reception = login("rec-" + s);
        finance = login("fin-" + s);
    }

    private UUID user(UUID hospital, String username, Department d) {
        AppUser u = new AppUser(hospital, username, "اسم " + username, EnumSet.of(d));
        u.setPasswordHash(encoder.encode(PASSWORD));
        return users.save(u).getId();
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

    private BigDecimal total(String field) throws Exception {
        Object v = JsonPath.read(body(mvc.perform(get("/api/v1/admissions/" + admission + "/account").cookie(finance))), "$.totals." + field);
        return new BigDecimal(v.toString()).setScale(2);
    }

    private String orderCbcAndCollect() throws Exception {
        List<String> ids = JsonPath.read(body(mvc.perform(get("/api/v1/catalog/services").param("q", "CBC").cookie(doctor))),
                "$[?(@.code == 'CBC')].id");
        String order = JsonPath.read(body(postJson(doctor, "/api/v1/admissions/" + admission + "/orders",
                "{\"serviceIds\":[\"" + ids.get(0) + "\"],\"priority\":\"ROUTINE\"}")), "$[0].id");
        postJson(lab, "/api/v1/orders/" + order + "/sample-received", "{}").andExpect(status().isOk());
        return order;
    }

    @Test
    void accountAddsBedNightsPerformedOrdersAndManualItems() throws Exception {
        assertThat(total("gross")).isEqualByComparingTo("1500.00"); // one night, FIRST
        String order = orderCbcAndCollect();
        postJson(lab, "/api/v1/orders/" + order + "/sample-received", "{}").andExpect(status().isConflict()); // charged once
        assertThat(total("gross")).isEqualByComparingTo("1650.00");
        postJson(finance, "/api/v1/admissions/" + admission + "/charges", "{\"description\":\"مستلزمات\",\"quantity\":2,\"unitPrice\":75.5}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.amount").value(151.0));
        postJson(reception, "/api/v1/admissions/" + admission + "/charges", "{\"description\":\"x\",\"quantity\":1,\"unitPrice\":1}")
                .andExpect(status().isForbidden());
        assertThat(total("gross")).isEqualByComparingTo("1801.00");
    }

    @Test
    void depositsAreIdempotentAndRefundsLimitedToOverpayment() throws Exception {
        String key = UUID.randomUUID().toString();
        String json = "{\"type\":\"DEPOSIT\",\"method\":\"CASH\",\"amount\":2000}";
        String first = body(mvc.perform(post("/api/v1/admissions/" + admission + "/payments").with(csrf()).cookie(reception)
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isCreated()));
        String again = body(mvc.perform(post("/api/v1/admissions/" + admission + "/payments").with(csrf()).cookie(reception)
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(json)));
        assertThat((String) JsonPath.read(again, "$.receiptNo")).isEqualTo(JsonPath.read(first, "$.receiptNo"));
        assertThat(total("paid")).isEqualByComparingTo("2000.00");
        assertThat(total("balance")).isEqualByComparingTo("-500.00");

        postJson(reception, "/api/v1/admissions/" + admission + "/payments", "{\"type\":\"REFUND\",\"method\":\"CASH\",\"amount\":100}")
                .andExpect(status().isForbidden());
        postJson(finance, "/api/v1/admissions/" + admission + "/payments", "{\"type\":\"REFUND\",\"method\":\"CASH\",\"amount\":600}")
                .andExpect(status().isUnprocessableEntity());
        postJson(finance, "/api/v1/admissions/" + admission + "/payments", "{\"type\":\"REFUND\",\"method\":\"CASH\",\"amount\":500}")
                .andExpect(status().isCreated());
        assertThat(total("balance")).isEqualByComparingTo("0.00");
        mvc.perform(get("/api/v1/cashier/day").cookie(finance))
                .andExpect(jsonPath("$.received").value(2000.0)).andExpect(jsonPath("$.refunded").value(500.0));
        // Reception opens the cashier screen (EDIT implies VIEW) and sees only what it took itself.
        mvc.perform(get("/api/v1/me").cookie(reception)).andExpect(jsonPath("$.permissions.PAYMENTS").value(org.hamcrest.Matchers.hasItem("VIEW")));
        mvc.perform(get("/api/v1/cashier/day").cookie(reception))
                .andExpect(jsonPath("$.received").value(2000.0)).andExpect(jsonPath("$.refunded").value(0.0));
    }

    @Test
    void smallDiscountsPassLargeOnesWaitForFinance() throws Exception {
        postJson(reception, "/api/v1/admissions/" + admission + "/discounts", "{\"kind\":\"PERCENT\",\"value\":10,\"reason\":\"موظف\"}")
                .andExpect(jsonPath("$.status").value("APPROVED"));
        assertThat(total("discount")).isEqualByComparingTo("150.00");
        String big = JsonPath.read(body(postJson(reception, "/api/v1/admissions/" + admission + "/discounts",
                "{\"kind\":\"AMOUNT\",\"value\":900,\"reason\":\"حالة إنسانية\"}").andExpect(jsonPath("$.status").value("PENDING"))), "$.id");
        assertThat(total("discount")).isEqualByComparingTo("150.00");
        postJson(reception, "/api/v1/discounts/" + big + "/approve", "{}").andExpect(status().isForbidden());
        assertThat(body(mvc.perform(get("/api/v1/discounts/pending").cookie(finance)))).contains(big);
        postJson(finance, "/api/v1/discounts/" + big + "/approve", "{}").andExpect(status().isNoContent());
        assertThat(total("discount")).isEqualByComparingTo("1050.00");
        assertThat(total("net")).isEqualByComparingTo("450.00");
    }

    @Test
    void dischargeNeedsTheDoctorsOrderFinishedTestsAndASettledBill() throws Exception {
        String order = orderCbcAndCollect();
        postJson(reception, "/api/v1/admissions/" + admission + "/discharge", "{}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DISCHARGE_NOT_READY"));

        postJson(nurse, "/api/v1/admissions/" + admission + "/discharge-order", "{\"type\":\"HOME\",\"summary\":\"x\"}").andExpect(status().isForbidden());
        postJson(doctor, "/api/v1/admissions/" + admission + "/discharge-order",
                "{\"type\":\"HOME\",\"summary\":\"تحسن، الحرارة طبيعية\",\"followUp\":\"عيادة بعد أسبوع\"}").andExpect(status().isOk());
        postJson(lab, "/api/v1/orders/" + order + "/results", "{\"comment\":\"طبيعي\"}");
        postJson(lab, "/api/v1/orders/" + order + "/results/approve", "{}");

        String checklist = body(mvc.perform(get("/api/v1/admissions/" + admission + "/discharge-checklist").cookie(reception)));
        assertThat((Boolean) JsonPath.read(checklist, "$.ready")).isFalse();
        assertThat((List<Boolean>) JsonPath.read(checklist, "$.items[?(@.key == 'BALANCE')].done")).containsExactly(false);

        postJson(reception, "/api/v1/admissions/" + admission + "/payments", "{\"type\":\"PAYMENT\",\"method\":\"CARD\",\"amount\":1650}")
                .andExpect(status().isCreated());
        postJson(finance, "/api/v1/admissions/" + admission + "/discharge", "{}").andExpect(status().isForbidden()); // reception completes it
        postJson(reception, "/api/v1/admissions/" + admission + "/discharge", "{}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISCHARGED"));

        assertThat(beds.findById(bed).orElseThrow().getStatus()).isEqualTo(BedStatus.CLEANING);
        mvc.perform(get("/api/v1/admissions/" + admission + "/account").cookie(finance))
                .andExpect(jsonPath("$.status").value("DISCHARGED"))
                .andExpect(jsonPath("$.charges[?(@.kind == 'BED_DAY')].estimated").value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath("$.totals.balance").value(0.0));
        List<String> cbc = JsonPath.read(body(mvc.perform(get("/api/v1/catalog/services").param("q", "CBC").cookie(doctor))), "$[?(@.code == 'CBC')].id");
        postJson(doctor, "/api/v1/admissions/" + admission + "/orders", "{\"serviceIds\":[\"" + cbc.get(0) + "\"],\"priority\":\"ROUTINE\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ADMISSION_CLOSED"));
    }

    @Test
    void onlyAccountDepartmentsSeeTheBillAndOnlyTheirHospital() throws Exception {
        mvc.perform(get("/api/v1/admissions/" + admission + "/account").cookie(nurse)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admissions/" + admission + "/account").cookie(reception)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admissions/" + otherAdmission + "/account").cookie(finance)).andExpect(status().isNotFound());
        postJson(reception, "/api/v1/admissions/" + otherAdmission + "/payments", "{\"type\":\"DEPOSIT\",\"method\":\"CASH\",\"amount\":10}")
                .andExpect(status().isNotFound());
        assertThat(body(mvc.perform(get("/api/v1/accounts").cookie(finance)))).contains("مريض " + s).doesNotContain("غريب " + s);
    }
}
