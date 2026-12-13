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

class PharmacyFlowIT extends IntegrationTestBase {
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
    private UUID ward;
    private UUID admission;
    private Cookie doctor;
    private Cookie nurse;
    private Cookie pharmacist;
    private Cookie finance;
    private Cookie pharmacistB;
    private String ceftriaxone;

    @BeforeEach
    void seed() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 8);
        UUID a = hospitals.create("A " + s).getId();
        UUID b = hospitals.create("B " + s).getId();
        UUID doc = user(a, "doc-" + s, Department.DOCTOR);
        user(a, "nurse-" + s, Department.NURSE);
        user(a, "ph-" + s, Department.PHARMACY);
        user(a, "fin-" + s, Department.FINANCE);
        user(b, "phb-" + s, Department.PHARMACY);
        Ward w = wards.save(new Ward(a, "جراحة", "2"));
        ward = w.getId();
        admission = admit(a, w, doc, "P-" + s);
        doctor = login("doc-" + s);
        nurse = login("nurse-" + s);
        pharmacist = login("ph-" + s);
        finance = login("fin-" + s);
        pharmacistB = login("phb-" + s);
        ceftriaxone = ((List<String>) JsonPath.read(getJson(doctor, "/api/v1/pharmacy/drugs"), "$[?(@.code == 'CEFTRIAXONE_1G')].id")).get(0);
        String soon = LocalDate.now(HospitalClock.ZONE).plusDays(30).toString();
        String later = LocalDate.now(HospitalClock.ZONE).plusDays(300).toString();
        postJson(pharmacist, "/api/v1/pharmacy/drugs/" + ceftriaxone + "/batches",
                "{\"batchNo\":\"B-LATE\",\"expiryDate\":\"" + later + "\",\"quantity\":10,\"supplier\":\"المتحدة\"}").andExpect(status().isCreated());
        postJson(pharmacist, "/api/v1/pharmacy/drugs/" + ceftriaxone + "/batches",
                "{\"batchNo\":\"B-SOON\",\"expiryDate\":\"" + soon + "\",\"quantity\":3}").andExpect(status().isCreated());
    }

    private String prescribe() throws Exception {
        return JsonPath.read(body(postJson(doctor, "/api/v1/admissions/" + admission + "/prescriptions",
                "{\"drugId\":\"" + ceftriaxone + "\",\"dose\":\"1 جم\",\"route\":\"IV\",\"frequencyCode\":\"Q8H\"}").andExpect(status().isCreated())), "$.id");
    }

    private String request(String rx, int qty) throws Exception {
        return JsonPath.read(body(postJson(nurse, "/api/v1/admissions/" + admission + "/dispense-requests",
                "{\"lines\":[{\"prescriptionId\":\"" + rx + "\",\"quantity\":" + qty + "}]}").andExpect(status().isCreated())), "$.request.id");
    }

    private String dispense(String requestId, int qty) throws Exception {
        String lineId = JsonPath.read(getJson(pharmacist, "/api/v1/pharmacy/requests/" + requestId), "$.lines[0].id");
        postJson(pharmacist, "/api/v1/pharmacy/requests/" + requestId + "/dispense", "{\"lines\":[{\"lineId\":\"" + lineId + "\",\"quantity\":" + qty + "}]}")
                .andExpect(status().isOk());
        return lineId;
    }

    /** Units left in each batch; an emptied batch is no longer listed. */
    private List<Integer> batchQuantities() throws Exception {
        String stock = getJson(pharmacist, "/api/v1/pharmacy/stock");
        return List.of(units(stock, "B-SOON"), units(stock, "B-LATE"));
    }

    private static int units(String stock, String batchNo) {
        List<Integer> q = JsonPath.read(stock, "$[?(@.code == 'CEFTRIAXONE_1G')].batches[?(@.batchNo == '" + batchNo + "')].quantity");
        return q.isEmpty() ? 0 : q.get(0);
    }

    @Test
    void theWardRequestsADaysSupplyAndThePharmacyDispensesEarliestExpiryFirst() throws Exception {
        String rx = prescribe();
        String proposal = getJson(nurse, "/api/v1/admissions/" + admission + "/dispense-proposal");
        assertThat((List<Integer>) JsonPath.read(proposal, "$.lines[?(@.prescriptionId == '" + rx + "')].suggested")).containsExactly(3);
        assertThat((Integer) JsonPath.read(proposal, "$.lines[0].onHand")).isEqualTo(13);

        String req = request(rx, 4);
        postJson(nurse, "/api/v1/admissions/" + admission + "/dispense-requests",
                "{\"lines\":[{\"prescriptionId\":\"" + rx + "\",\"quantity\":1}]}").andExpect(status().isConflict());
        String lineId = JsonPath.read(getJson(pharmacist, "/api/v1/pharmacy/requests/" + req), "$.lines[0].id");
        postJson(nurse, "/api/v1/pharmacy/requests/" + req + "/dispense", "{\"lines\":[{\"lineId\":\"" + lineId + "\",\"quantity\":4}]}")
                .andExpect(status().isForbidden());
        dispense(req, 4);
        assertThat(batchQuantities()).containsExactly(0, 9);

        String account = getJson(finance, "/api/v1/admissions/" + admission + "/account");
        List<Object> drug = JsonPath.read(account, "$.charges[?(@.kind == 'DRUG')].amount");
        assertThat(drug).hasSize(1);
        assertThat(dec(drug.get(0))).isEqualByComparingTo("720");
        postJson(pharmacist, "/api/v1/pharmacy/requests/" + req + "/dispense", "{\"lines\":[{\"lineId\":\"" + lineId + "\",\"quantity\":1}]}")
                .andExpect(status().isConflict());

        // The nurse's round now shows the units on the ward, and giving a dose uses one.
        String mar = getJson(nurse, "/api/v1/wards/" + ward + "/mar");
        assertThat((List<Integer>) JsonPath.read(mar, "$.patients[0].doses[?(@.prescriptionId == '" + rx + "')].onWard")).contains(4);
        String at = ((List<String>) JsonPath.read(mar, "$.patients[0].doses[?(@.prescriptionId == '" + rx + "')].scheduledAt")).get(0);
        postJson(nurse, "/api/v1/prescriptions/" + rx + "/doses", "{\"scheduledAt\":\"" + at + "\",\"status\":\"GIVEN\"}").andExpect(status().isCreated());
        mar = getJson(nurse, "/api/v1/wards/" + ward + "/mar");
        assertThat((List<Integer>) JsonPath.read(mar, "$.patients[0].doses[?(@.prescriptionId == '" + rx + "')].onWard")).contains(3);
    }

    @Test
    void thePharmacyCannotDispenseMoreThanItHas() throws Exception {
        String rx = prescribe();
        String req = request(rx, 20);
        String lineId = JsonPath.read(getJson(pharmacist, "/api/v1/pharmacy/requests/" + req), "$.lines[0].id");
        postJson(pharmacist, "/api/v1/pharmacy/requests/" + req + "/dispense", "{\"lines\":[{\"lineId\":\"" + lineId + "\",\"quantity\":20}]}")
                .andExpect(status().isUnprocessableEntity());
        assertThat(batchQuantities()).containsExactly(3, 10);
        String stock = getJson(pharmacist, "/api/v1/pharmacy/stock");
        assertThat((List<Boolean>) JsonPath.read(stock, "$[?(@.code == 'CEFTRIAXONE_1G')].short_")).containsExactly(true); // 13 < 50
        postJson(pharmacist, "/api/v1/pharmacy/drugs/" + ceftriaxone + "/batches",
                "{\"batchNo\":\"OLD\",\"expiryDate\":\"" + LocalDate.now(HospitalClock.ZONE) + "\",\"quantity\":5}").andExpect(status().isUnprocessableEntity());
        postJson(nurse, "/api/v1/pharmacy/drugs/" + ceftriaxone + "/batches",
                "{\"batchNo\":\"X\",\"expiryDate\":\"2030-01-01\",\"quantity\":5}").andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/pharmacy/requests/" + req).cookie(pharmacistB)).andExpect(status().isNotFound());
    }

    @Test
    void aReceivedReturnRestocksAndCreditsTheBill() throws Exception {
        String rx = prescribe();
        String line = dispense(request(rx, 4), 4); // 3 from B-SOON, 1 from B-LATE
        postJson(nurse, "/api/v1/pharmacy/lines/" + line + "/returns", "{\"quantity\":5}").andExpect(status().isUnprocessableEntity());
        postJson(nurse, "/api/v1/pharmacy/lines/" + line + "/returns", "{\"quantity\":2,\"reason\":\"العلاج اتغير\"}").andExpect(status().isCreated());
        postJson(nurse, "/api/v1/pharmacy/lines/" + line + "/returns", "{\"quantity\":3}").andExpect(status().isUnprocessableEntity());

        String returnId = ((List<String>) JsonPath.read(getJson(pharmacist, "/api/v1/pharmacy/returns"), "$[?(@.lineId == '" + line + "')].id")).get(0);
        postJson(nurse, "/api/v1/pharmacy/returns/" + returnId + "/receive", "{}").andExpect(status().isForbidden());
        postJson(pharmacist, "/api/v1/pharmacy/returns/" + returnId + "/receive", "{}").andExpect(status().isNoContent());
        postJson(pharmacist, "/api/v1/pharmacy/returns/" + returnId + "/receive", "{}").andExpect(status().isConflict());
        assertThat(batchQuantities()).containsExactly(1, 10); // latest expiry refilled first

        String account = getJson(finance, "/api/v1/admissions/" + admission + "/account");
        List<Object> live = JsonPath.read(account, "$.charges[?(@.kind == 'DRUG' && @.voided == false)].amount");
        assertThat(live).hasSize(1);
        assertThat(dec(live.get(0))).isEqualByComparingTo("360");
        assertThat((List<Object>) JsonPath.read(account, "$.charges[?(@.kind == 'DRUG' && @.voided == true)]")).hasSize(1);
    }
}
