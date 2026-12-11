package eg.wmsolutions.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eg.wmsolutions.hospital.adt.BedRepository;
import eg.wmsolutions.hospital.adt.Bed;
import eg.wmsolutions.hospital.adt.BedStatus;
import eg.wmsolutions.hospital.adt.Ward;
import eg.wmsolutions.hospital.adt.WardRepository;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.identity.AppUser;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.HospitalService;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

class PricingFlowIT extends IntegrationTestBase {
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
    private Cookie doctor;
    private Cookie lab;
    private Cookie reception;
    private Cookie finance;

    @BeforeEach
    void seed() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 8);
        UUID a = hospitals.create("A " + s).getId();
        user(a, "doc-" + s, Department.DOCTOR);
        user(a, "lab-" + s, Department.LAB);
        user(a, "rec-" + s, Department.RECEPTION);
        user(a, "fin-" + s, Department.FINANCE);
        Ward w = wards.save(new Ward(a, "جراحة", "2"));
        bed1 = beds.save(new Bed(a, w.getId(), "1-" + s, "FIRST", BedStatus.FREE)).getId();
        bed2 = beds.save(new Bed(a, w.getId(), "2-" + s, "FIRST", BedStatus.FREE)).getId();
        doctor = login("doc-" + s);
        lab = login("lab-" + s);
        reception = login("rec-" + s);
        finance = login("fin-" + s);
    }

    private void user(UUID hospital, String username, Department d) {
        AppUser u = new AppUser(hospital, username, "اسم " + username, EnumSet.of(d));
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

    private String body(ResultActions r) throws Exception {
        return r.andReturn().getResponse().getContentAsString();
    }

    private String cashListId() throws Exception {
        List<String> ids = JsonPath.read(body(mvc.perform(get("/api/v1/price-lists").cookie(finance))), "$[?(@.cash == true)].id");
        return ids.get(0);
    }

    private String serviceId(String code) throws Exception {
        List<String> ids = JsonPath.read(body(mvc.perform(get("/api/v1/catalog/services").param("q", code).cookie(doctor))),
                "$[?(@.code == '" + code + "')].id");
        return ids.get(0);
    }

    private String admit(UUID bed, String payerJson) throws Exception {
        String patient = JsonPath.read(body(postJson(reception, "/api/v1/patients",
                "{\"fullName\":\"مريض " + UUID.randomUUID().toString().substring(0, 5) + "\",\"gender\":\"MALE\"}")), "$.id");
        return JsonPath.read(body(postJson(reception, "/api/v1/admissions", "{\"patientId\":\"" + patient + "\",\"bedId\":\"" + bed
                + "\",\"attendingDoctor\":\"د. سامي\",\"reason\":\"ألم\"," + payerJson + "}").andExpect(status().isCreated())), "$.id");
    }

    private void performOrder(String admission, String code) throws Exception {
        String order = JsonPath.read(body(postJson(doctor, "/api/v1/admissions/" + admission + "/orders",
                "{\"serviceIds\":[\"" + serviceId(code) + "\"],\"priority\":\"ROUTINE\"}")), "$[0].id");
        postJson(lab, "/api/v1/orders/" + order + "/sample-received", "{}").andExpect(status().isOk());
    }

    private Map<String, Object> totals(String admission) throws Exception {
        return JsonPath.read(body(mvc.perform(get("/api/v1/admissions/" + admission + "/account").cookie(finance))), "$.totals");
    }

    private static BigDecimal dec(Object v) {
        return new BigDecimal(v.toString());
    }

    private String contract(String listId, String extra) throws Exception {
        return JsonPath.read(body(postJson(finance, "/api/v1/contracts", "{\"name\":\"AXA " + s + "\",\"payerKind\":\"INSURER\",\"priceListId\":\""
                + listId + "\",\"coveragePercent\":80,\"discountPercent\":10,\"validFrom\":\"" + LocalDate.now(HospitalClock.ZONE).minusDays(1)
                + "\",\"active\":true,\"exclusions\":[{\"itemType\":\"SERVICE\",\"itemKey\":\"CT_BRAIN\"}]" + extra + "}")
                .andExpect(status().isCreated())), "$.id");
    }

    @Test
    void newHospitalsStartWithACashListFromTheDefaultPrices() throws Exception {
        String detail = body(mvc.perform(get("/api/v1/price-lists/" + cashListId()).cookie(finance)).andExpect(status().isOk()));
        assertThat(dec(((List<Object>) JsonPath.read(detail, "$.lines[?(@.itemKey == 'CBC')].price")).get(0))).isEqualByComparingTo("150");
        assertThat(dec(((List<Object>) JsonPath.read(detail, "$.lines[?(@.itemKey == 'FIRST')].price")).get(0))).isEqualByComparingTo("1500");
        mvc.perform(get("/api/v1/price-lists").cookie(doctor)).andExpect(status().isForbidden());
        postJson(reception, "/api/v1/price-lists", "{\"name\":\"x\"}").andExpect(status().isForbidden());
    }

    @Test
    void anApprovedPriceChangeAppliesToNewChargesOnly() throws Exception {
        String admission = admit(bed1, "\"payerType\":\"CASH\"");
        performOrder(admission, "CBC");
        String today = LocalDate.now(HospitalClock.ZONE).toString();
        postJson(finance, "/api/v1/price-lists/" + cashListId() + "/versions", "{\"validFrom\":\"" + LocalDate.now(HospitalClock.ZONE).minusDays(1)
                + "\",\"lines\":[{\"itemType\":\"SERVICE\",\"itemKey\":\"CBC\",\"price\":200}]}").andExpect(status().isUnprocessableEntity());
        String version = JsonPath.read(body(postJson(finance, "/api/v1/price-lists/" + cashListId() + "/versions",
                "{\"validFrom\":\"" + today + "\",\"note\":\"زيادة\",\"lines\":[{\"itemType\":\"SERVICE\",\"itemKey\":\"CBC\",\"price\":200},"
                        + "{\"itemType\":\"BED\",\"itemKey\":\"FIRST\",\"price\":1500}]}").andExpect(status().isCreated())), "$.id");
        performOrder(admission, "CBC"); // pending version: still the old price
        assertThat(dec(totals(admission).get("gross"))).isEqualByComparingTo("1800"); // 1500 + 150 + 150
        postJson(finance, "/api/v1/price-list-versions/" + version + "/approve", "{}").andExpect(status().isNoContent());
        performOrder(admission, "CBC");
        assertThat(dec(totals(admission).get("gross"))).isEqualByComparingTo("2000"); // + 200, older lines unchanged
    }

    @Test
    void contractPatientsShareTheBillWithThePayer() throws Exception {
        String contractId = contract(cashListId(), "");
        String admission = admit(bed1, "\"payerType\":\"CONTRACT\",\"contractId\":\"" + contractId + "\"");
        performOrder(admission, "CBC");
        performOrder(admission, "CT_BRAIN");
        Map<String, Object> t = totals(admission);
        // Bed 1500 -> 150 discount, payer 1080, patient 270. CBC 150 -> 15, 108, 27. CT_BRAIN excluded: patient 1200.
        assertThat(dec(t.get("gross"))).isEqualByComparingTo("2850");
        assertThat(dec(t.get("contractDiscount"))).isEqualByComparingTo("165");
        assertThat(dec(t.get("payer"))).isEqualByComparingTo("1188");
        assertThat(dec(t.get("net"))).isEqualByComparingTo("1497");

        String quote = body(postJson(doctor, "/api/v1/pricing/quote", "{\"admissionId\":\"" + admission + "\",\"serviceIds\":[\""
                + serviceId("CBC") + "\",\"" + serviceId("CT_BRAIN") + "\"]}").andExpect(status().isOk()));
        assertThat(dec(JsonPath.read(quote, "$.patientTotal"))).isEqualByComparingTo("1227");
        assertThat((List<Boolean>) JsonPath.read(quote, "$.lines[?(@.excluded == true)].excluded")).hasSize(1);
    }

    @Test
    void theCapMovesTheRestToThePatientAndDischargeOpensAClaim() throws Exception {
        String contractId = contract(cashListId(), ",\"maxPerAdmission\":1000");
        String admission = admit(bed2, "\"payerType\":\"CONTRACT\",\"contractId\":\"" + contractId + "\"");
        Map<String, Object> t = totals(admission);
        assertThat(dec(t.get("payer"))).isEqualByComparingTo("1000"); // 1080 capped
        assertThat(dec(t.get("net"))).isEqualByComparingTo("350"); // 270 + 80

        postJson(doctor, "/api/v1/admissions/" + admission + "/discharge-order", "{\"type\":\"HOME\",\"summary\":\"تحسن\"}").andExpect(status().isOk());
        postJson(reception, "/api/v1/admissions/" + admission + "/discharge", "{}").andExpect(status().isConflict()); // patient share unpaid
        postJson(reception, "/api/v1/admissions/" + admission + "/payments", "{\"type\":\"PAYMENT\",\"method\":\"CASH\",\"amount\":350}");
        postJson(reception, "/api/v1/admissions/" + admission + "/discharge", "{}").andExpect(status().isOk());

        String claims = body(mvc.perform(get("/api/v1/claims").cookie(finance)).andExpect(status().isOk()));
        List<String> ids = JsonPath.read(claims, "$[?(@.admissionId == '" + admission + "')].id");
        assertThat(dec(((List<Object>) JsonPath.read(claims, "$[?(@.admissionId == '" + admission + "')].amount")).get(0))).isEqualByComparingTo("1000");
        postJson(finance, "/api/v1/claims/" + ids.get(0) + "/settle", "{\"amount\":1200}").andExpect(status().isUnprocessableEntity());
        postJson(finance, "/api/v1/claims/" + ids.get(0) + "/settle", "{\"amount\":950,\"reference\":\"شيك 1234\"}").andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/claims").cookie(reception)).andExpect(status().isForbidden());
    }

    @Test
    void admittingOnAContractNeedsAUsableContract() throws Exception {
        String patient = JsonPath.read(body(postJson(reception, "/api/v1/patients", "{\"fullName\":\"مريض تعاقد\",\"gender\":\"FEMALE\"}")), "$.id");
        String base = "{\"patientId\":\"" + patient + "\",\"bedId\":\"" + bed1 + "\",\"attendingDoctor\":\"د. سامي\",\"reason\":\"ألم\",\"payerType\":\"CONTRACT\"";
        postJson(reception, "/api/v1/admissions", base + "}").andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fields.contractId").exists());
        String contractId = contract(cashListId(), "");
        mvc.perform(put("/api/v1/contracts/" + contractId).with(csrf()).cookie(finance).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"AXA " + s + "\",\"payerKind\":\"INSURER\",\"priceListId\":\"" + cashListId()
                        + "\",\"coveragePercent\":80,\"discountPercent\":10,\"validFrom\":\"2026-01-01\",\"active\":false}")).andExpect(status().isOk());
        postJson(reception, "/api/v1/admissions", base + ",\"contractId\":\"" + contractId + "\"}").andExpect(status().isUnprocessableEntity());
        assertThat(body(mvc.perform(get("/api/v1/contracts").cookie(reception)).andExpect(status().isOk()))).contains("AXA " + s);
    }
}
