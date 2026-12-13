package eg.wmsolutions.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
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
import eg.wmsolutions.hospital.identity.Action;
import eg.wmsolutions.hospital.identity.AppUser;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.HospitalService;
import eg.wmsolutions.hospital.identity.PermissionService;
import eg.wmsolutions.hospital.identity.Screen;
import eg.wmsolutions.hospital.patients.Gender;
import eg.wmsolutions.hospital.patients.Patient;
import eg.wmsolutions.hospital.patients.PatientRepository;
import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The in-house part of a penetration test. Finds every API endpoint by itself (new screens are covered without
 * anyone adding them here) and checks:
 * <ol>
 *   <li>every endpoint outside login and "who am I" carries a permission rule (deny by default);</li>
 *   <li>signed-out requests are refused, every department is refused exactly where the permission matrix says, and
 *       allowed departments are let through, with no server errors;</li>
 *   <li>a user of another hospital, even in a department that may use the screen, never gets this hospital's real
 *       patients, admissions, orders, prescriptions, operations, medicines requests, bills or contracts.</li>
 * </ol>
 */
class AuthorizationSweepIT extends IntegrationTestBase {
    private static final String PASSWORD = "Strong-Pass-123"; // gitleaks:allow (test-only password)
    private static final Pattern CAN = Pattern.compile("@perm\\.can\\(authentication,\\s*'(\\w+)',\\s*'(\\w+)'\\)");
    private static final org.springframework.core.ParameterNameDiscoverer NAMES = new org.springframework.core.DefaultParameterNameDiscoverer();
    private static final Set<String> PUBLIC_PREFIXES = Set.of("/api/v1/auth/", "/api/v1/me");

    @Autowired MockMvc mvc;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapping;
    @Autowired PermissionService permissions;
    @Autowired HospitalService hospitals;
    @Autowired AppUserRepository users;
    @Autowired WardRepository wards;
    @Autowired BedRepository beds;
    @Autowired PatientRepository patients;
    @Autowired AdmissionRepository admissions;
    @Autowired PasswordEncoder encoder;

    record Endpoint(HttpMethod method, String path, HandlerMethod handler, String rule) {
        String label() {
            return method + " " + path;
        }

        boolean hasBody() {
            for (MethodParameter p : handler.getMethodParameters()) {
                if (p.hasParameterAnnotation(RequestBody.class)) {
                    return true;
                }
            }
            return false;
        }
    }

    private String s;
    private UUID hospitalA;
    private UUID hospitalB;
    private final Map<Department, Cookie> inA = new EnumMap<>(Department.class);
    private final Map<Department, Cookie> inB = new EnumMap<>(Department.class);

    @BeforeEach
    void seed() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 8);
        hospitalA = hospitals.create("A " + s).getId();
        hospitalB = hospitals.create("B " + s).getId();
        for (Department d : Department.values()) {
            inA.put(d, login(user(hospitalA, "a-" + d.name().toLowerCase() + "-" + s, d)));
            inB.put(d, login(user(hospitalB, "b-" + d.name().toLowerCase() + "-" + s, d)));
        }
    }

    // ---------------------------------------------------------------- helpers

    private String user(UUID hospital, String username, Department d) {
        AppUser u = new AppUser(hospital, username, "اسم " + username, EnumSet.of(d));
        u.setPasswordHash(encoder.encode(PASSWORD));
        users.save(u);
        return username;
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

    private List<Endpoint> endpoints() {
        List<Endpoint> out = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> e : mapping.getHandlerMethods().entrySet()) {
            RequestMappingInfo info = e.getKey();
            Set<String> paths = info.getPathPatternsCondition() != null ? info.getPathPatternsCondition().getPatternValues()
                    : info.getPatternValues();
            Set<org.springframework.web.bind.annotation.RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String path : paths) {
                if (!path.startsWith("/api/")) {
                    continue;
                }
                for (var m : methods.isEmpty() ? Set.of(org.springframework.web.bind.annotation.RequestMethod.GET) : methods) {
                    out.add(new Endpoint(HttpMethod.valueOf(m.name()), path, e.getValue(), rule(e.getValue())));
                }
            }
        }
        out.sort((x, y) -> x.label().compareTo(y.label()));
        return out;
    }

    private static String rule(HandlerMethod h) {
        PreAuthorize p = AnnotatedElementUtils.findMergedAnnotation(h.getMethod(), PreAuthorize.class);
        if (p == null) {
            p = AnnotatedElementUtils.findMergedAnnotation(h.getBeanType(), PreAuthorize.class);
        }
        return p == null ? null : p.value();
    }

    private static boolean isPublic(Endpoint e) {
        return PUBLIC_PREFIXES.stream().anyMatch(e.path()::startsWith);
    }

    /** The rule with each permission replaced by what the hospital's matrix gives this department. */
    private boolean allowed(Endpoint e, UUID hospital, Department d) {
        Matcher m = CAN.matcher(e.rule());
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            boolean can = permissions.can(hospital, d, Screen.valueOf(m.group(1)), Action.valueOf(m.group(2)));
            m.appendReplacement(sb, String.valueOf(can));
        }
        m.appendTail(sb);
        return Boolean.TRUE.equals(new SpelExpressionParser().parseExpression(sb.toString()).getValue(Boolean.class));
    }

    private static String sample(Class<?> type) {
        if (type == UUID.class) {
            return UUID.randomUUID().toString();
        }
        if (type == LocalDate.class) {
            return LocalDate.now(HospitalClock.ZONE).toString();
        }
        if (type == LocalDateTime.class) {
            return LocalDateTime.now(HospitalClock.ZONE).withNano(0).toString();
        }
        if (type.isEnum()) {
            return type.getEnumConstants()[0].toString();
        }
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class) {
            return "1";
        }
        if (type == boolean.class || type == Boolean.class) {
            return "false";
        }
        return "x";
    }

    /** A request for the endpoint: path variables from {@code ids} when known (else random), required query values, an empty body. */
    private MockHttpServletRequestBuilder build(Endpoint e, Map<String, String> ids) {
        Map<String, String> vars = new HashMap<>();
        Map<String, String> params = new LinkedHashMap<>();
        for (MethodParameter p : e.handler().getMethodParameters()) {
            p.initParameterNameDiscovery(NAMES);
            PathVariable pv = p.getParameterAnnotation(PathVariable.class);
            if (pv != null) {
                String name = !pv.value().isEmpty() ? pv.value() : !pv.name().isEmpty() ? pv.name() : p.getParameterName();
                vars.put(name, sample(p.getParameterType()));
            }
            RequestParam rp = p.getParameterAnnotation(RequestParam.class);
            if (rp != null && rp.required() && ValueConstants.DEFAULT_NONE.equals(rp.defaultValue())) {
                String name = !rp.value().isEmpty() ? rp.value() : !rp.name().isEmpty() ? rp.name() : p.getParameterName();
                params.put(name, sample(p.getParameterType()));
            }
        }
        String uri = e.path();
        Matcher m = Pattern.compile("([\\w-]+)/\\{(\\w+)}").matcher(e.path());
        while (m.find()) {
            String value = ids.getOrDefault(m.group(1), vars.getOrDefault(m.group(2), UUID.randomUUID().toString()));
            uri = uri.replace("{" + m.group(2) + "}", value);
        }
        MockHttpServletRequestBuilder b = request(e.method(), uri);
        params.forEach(b::param);
        if (e.method() != HttpMethod.GET) {
            b.with(csrf());
        }
        if (e.hasBody()) {
            b.contentType(MediaType.APPLICATION_JSON).content("{}");
        }
        return b;
    }

    private int call(Endpoint e, Cookie who, Map<String, String> ids) throws Exception {
        MockHttpServletRequestBuilder b = build(e, ids);
        if (who != null) {
            b.cookie(who);
        }
        return mvc.perform(b).andReturn().getResponse().getStatus();
    }

    // ---------------------------------------------------------------- 1. deny by default

    @Test
    void everyEndpointCarriesAPermissionRule() {
        List<String> unguarded = new ArrayList<>();
        for (Endpoint e : endpoints()) {
            if (!isPublic(e) && (e.rule() == null || !CAN.matcher(e.rule()).find())) {
                unguarded.add(e.label());
            }
        }
        assertThat(endpoints()).hasSizeGreaterThan(80);
        assertThat(unguarded).as("endpoints without @PreAuthorize(@perm.can(...))").isEmpty();
    }

    // ---------------------------------------------------------------- 2. the permission matrix, endpoint by endpoint

    @Test
    void everyDepartmentGetsExactlyWhatTheMatrixAllows() throws Exception {
        List<String> problems = new ArrayList<>();
        int checked = 0;
        int refusalsSeen = 0;
        Set<String> refusalCheckedOnlyByRule = new TreeSet<>();
        for (Endpoint e : endpoints()) {
            if (isPublic(e)) {
                continue;
            }
            int anonymous = call(e, null, Map.of());
            if (anonymous != 401) {
                problems.add(e.label() + " signed out -> " + anonymous);
            }
            for (Department d : Department.values()) {
                boolean may = allowed(e, hospitalA, d);
                int got = call(e, inA.get(d), Map.of());
                checked++;
                if (got >= 500) {
                    problems.add(e.label() + " as " + d + " -> server error " + got);
                } else if (may && (got == 401 || got == 403)) {
                    problems.add(e.label() + " as " + d + " refused (" + got + ") but the matrix allows it");
                } else if (!may) {
                    if (got == 403) {
                        refusalsSeen++;
                    } else if ((got == 400 || got == 422) && e.hasBody()) {
                        // the empty body is rejected before the permission check runs: nothing is read or changed
                        refusalCheckedOnlyByRule.add(e.label());
                    } else {
                        problems.add(e.label() + " as " + d + " -> " + got + " but the matrix refuses it");
                    }
                }
            }
        }
        System.out.printf("Authorization sweep: %d endpoint x department calls, %d refusals confirmed, %d write endpoints "
                + "refused by validation first (guarded by their rule): %s%n", checked, refusalsSeen, refusalCheckedOnlyByRule.size(),
                refusalCheckedOnlyByRule);
        assertThat(problems).isEmpty();
        assertThat(refusalsSeen).isGreaterThan(200);
    }

    // ---------------------------------------------------------------- 3. another hospital's records

    private String body(ResultActions r) throws Exception {
        return r.andReturn().getResponse().getContentAsString();
    }

    private ResultActions postJson(Department as, String path, String json) throws Exception {
        return mvc.perform(post(path).with(csrf()).cookie(inA.get(as)).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String first(Department as, String path, String jsonPath) throws Exception {
        List<String> found = JsonPath.read(mvc.perform(get(path).cookie(inA.get(as))).andReturn().getResponse().getContentAsString(), jsonPath);
        return found.get(0);
    }

    /** Real records of hospital A, keyed by the path segment that comes before their id. */
    private Map<String, String> hospitalARecords() throws Exception {
        UUID by = users.findAll().stream().filter(u -> u.getHospitalId().equals(hospitalA)).findFirst().orElseThrow().getId();
        Ward w = wards.save(new Ward(hospitalA, "جراحة", "2"));
        Bed bed = beds.save(new Bed(hospitalA, w.getId(), "S-" + s, "FIRST", BedStatus.OCCUPIED));
        Patient p = patients.save(new Patient(hospitalA, "S-" + s, "مريض سري", null, null, Gender.FEMALE, null, by));
        Admission a = admissions.save(new Admission(hospitalA, "A-S-" + s, p.getId(), bed.getId(), "د. سامي", "ألم", PayerType.CASH, null, by, null, null));
        Map<String, String> ids = new HashMap<>();
        ids.put("wards", w.getId().toString());
        ids.put("beds", bed.getId().toString());
        ids.put("patients", p.getId().toString());
        ids.put("admissions", a.getId().toString());

        String cbc = first(Department.DOCTOR, "/api/v1/catalog/services?q=CBC", "$[?(@.code == 'CBC')].id");
        ids.put("orders", JsonPath.read(body(postJson(Department.DOCTOR, "/api/v1/admissions/" + a.getId() + "/orders",
                "{\"serviceIds\":[\"" + cbc + "\"],\"priority\":\"ROUTINE\"}").andExpect(status().isCreated())), "$[0].id"));
        String drug = first(Department.DOCTOR, "/api/v1/pharmacy/drugs", "$[?(@.code == 'CEFTRIAXONE_1G')].id");
        String rx = JsonPath.read(body(postJson(Department.DOCTOR, "/api/v1/admissions/" + a.getId() + "/prescriptions",
                "{\"drugId\":\"" + drug + "\",\"dose\":\"1 جم\",\"route\":\"IV\",\"frequencyCode\":\"Q12H\"}").andExpect(status().isCreated())), "$.id");
        ids.put("prescriptions", rx);
        ids.put("drugs", drug);
        ids.put("requests", JsonPath.read(body(postJson(Department.NURSE, "/api/v1/admissions/" + a.getId() + "/dispense-requests",
                "{\"lines\":[{\"prescriptionId\":\"" + rx + "\",\"quantity\":2}]}").andExpect(status().isCreated())), "$.request.id"));
        String room = first(Department.DOCTOR, "/api/v1/operations/rooms", "$[*].id");
        String hernia = first(Department.DOCTOR, "/api/v1/operations/procedures", "$[?(@.code == 'HERNIA')].id");
        ids.put("operations", JsonPath.read(body(postJson(Department.DOCTOR, "/api/v1/operations", "{\"admissionId\":\"" + a.getId()
                + "\",\"procedureId\":\"" + hernia + "\",\"roomId\":\"" + room + "\",\"surgeon\":\"د. كريم\",\"startsAt\":\""
                + LocalDate.now(HospitalClock.ZONE).plusDays(1) + "T10:00\",\"minutes\":60}").andExpect(status().isCreated())), "$.id"));
        ids.put("payments", JsonPath.read(body(postJson(Department.RECEPTION, "/api/v1/admissions/" + a.getId() + "/payments",
                "{\"type\":\"DEPOSIT\",\"method\":\"CASH\",\"amount\":500}").andExpect(status().isCreated())), "$.id"));
        ids.put("charges", JsonPath.read(body(postJson(Department.FINANCE, "/api/v1/admissions/" + a.getId() + "/charges",
                "{\"description\":\"خدمة\",\"quantity\":1,\"unitPrice\":100}").andExpect(status().isCreated())), "$.id"));
        String cash = first(Department.FINANCE, "/api/v1/price-lists", "$[?(@.cash == true)].id");
        ids.put("price-lists", cash);
        ids.put("contracts", JsonPath.read(body(postJson(Department.FINANCE, "/api/v1/contracts", "{\"name\":\"تأمين " + s
                + "\",\"payerKind\":\"INSURER\",\"priceListId\":\"" + cash + "\",\"coveragePercent\":80,\"discountPercent\":0,\"validFrom\":\""
                + LocalDate.now(HospitalClock.ZONE) + "\",\"active\":true}").andExpect(status().isCreated())), "$.id"));
        return ids;
    }

    @Test
    void anotherHospitalNeverReachesThisHospitalsRecords() throws Exception {
        Map<String, String> ids = hospitalARecords();
        List<String> leaks = new ArrayList<>();
        Set<String> covered = new TreeSet<>();
        Set<String> controls = new TreeSet<>();
        for (Endpoint e : endpoints()) {
            if (isPublic(e)) {
                continue;
            }
            Matcher m = Pattern.compile("([\\w-]+)/\\{\\w+}").matcher(e.path());
            boolean usesRealId = false;
            while (m.find()) {
                usesRealId |= ids.containsKey(m.group(1));
            }
            if (!usesRealId) {
                continue;
            }
            Department may = null;
            for (Department d : Department.values()) {
                if (allowed(e, hospitalB, d)) {
                    may = d;
                    break;
                }
            }
            if (may == null) {
                continue;
            }
            covered.add(e.label());
            int got = call(e, inB.get(may), ids);
            if (got < 300 || got >= 500) {
                leaks.add(e.label() + " by hospital B " + may + " with hospital A's id -> " + got);
            }
            // control: the owner reaches the same record, so the refusal above is not just a wrong id
            if (e.method() == HttpMethod.GET) {
                Department own = null;
                for (Department d : Department.values()) {
                    if (allowed(e, hospitalA, d)) {
                        own = d;
                        break;
                    }
                }
                if (own != null) {
                    int mine = call(e, inA.get(own), ids);
                    if (mine == 200) {
                        controls.add(e.label());
                    }
                }
            }
        }
        System.out.printf("Cross-hospital sweep: %d endpoints tried with real ids of another hospital (%d reads confirmed with the "
                + "owner): %s%n", covered.size(), controls.size(), covered);
        assertThat(covered).hasSizeGreaterThan(30);
        assertThat(controls).hasSizeGreaterThan(10);
        assertThat(leaks).isEmpty();
    }
}
