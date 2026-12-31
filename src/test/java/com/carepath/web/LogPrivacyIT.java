package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.carepath.appointment.ClinicDay;
import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.RecordingMail;
import com.carepath.support.StaffFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * REL-6: a clinic's whole life over real HTTP, with the production settings, and then the mistakes. Nothing that
 * a person typed or was given may be in the output.
 */
@ActiveProfiles({"test", "prod"})
@TestPropertySource(properties = {"RUN_FLYWAY_ON_BOOT=true", "spring.data.redis.ssl.enabled=false",
        "carepath.security.rate-limit.enabled=true",
        "server.tomcat.remoteip.internal-proxies=172\\.30\\.0\\.10"})
@Import(RecordingMail.Config.class)
@ExtendWith(OutputCaptureExtension.class)
class LogPrivacyIT extends IntegrationTest {

    private static final String API = "/api/v1";
    private static final String MARK = "LogPrivacyIT was here, كمان بالعربي";

    @LocalServerPort
    int port;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    RecordingMail mail;
    @Autowired
    ArabicNameNormalizer names;
    @Autowired
    PlatformTransactionManager transactions;

    private final HttpClient http = HttpClient.newHttpClient();
    /** What must not be in the output, by what it is. */
    private final Map<String, String> secrets = new LinkedHashMap<>();
    private long clinic;

    /** Someone signed in: their access token. */
    private record Session(String token) {
    }

    private record Answer(int status, JsonNode json, String text) {
    }

    @Test
    void theWholeProduct_logsNothingPrivate(CapturedOutput output) throws Exception {
        mail.reset();
        PlatformFixtures.clearFacilities(jdbc);

        // The operator opens a clinic, and its administrator joins and invites the staff.
        Session operator = signIn("/platform/auth/login", Map.of(
                "email", secret("operator's email", PlatformFixtures.SEEDED_ADMIN_EMAIL),
                "password", secret("operator's password", "test-platform-admin-password")));
        String adminEmail = email("administrator");
        JsonNode opened = post(201, operator, "/platform/facilities", Map.of("type", "CLINIC", "name", "Nile clinic",
                "phone", secret("clinic's phone", "0862345917"), "license_number", "MOH-" + UUID.randomUUID(),
                "first_admin", Map.of("full_name", secret("administrator's name", "Hoda Mansour"),
                        "email", adminEmail))).json();
        clinic = opened.get("facility_id").asLong();
        String adminPassword = secret("administrator's password", "Administrator-pass-1");
        accept(opened, adminPassword);
        post(200, operator, "/platform/facilities/" + clinic + "/verify",
                Map.of("checks", List.of("LICENCE", "PHONE", "ADDRESS")));
        Session admin = staffSignIn(adminEmail, adminPassword);
        Session doctor = hire(admin, "doctor", "Karim Wahba", Map.of("staff_types", List.of("DOCTOR"),
                "specialty", "General practice"));
        Session desk = hire(admin, "receptionist", "شيماء البحيري", Map.of("staff_types", List.of("RECEPTIONIST")));
        String nurseEmail = email("nurse");
        invite(admin, nurseEmail, "Nadia Helmy", Map.of("staff_types", List.of("NURSE")));

        // The doctor's licence.
        String registration = secret("registration number", "7391846");
        send(200, "PUT", doctor, "/me/licence", json(Map.of("syndicate", "DOCTORS", "number", registration)));
        long licence = jdbc.queryForObject("SELECT id FROM doctor_licence WHERE clinic_id = ?", Long.class, clinic);
        get(200, operator, "/platform/doctors/" + licence);
        post(200, operator, "/platform/doctors/" + licence + "/verify", Map.of("checks", List.of("REGISTER", "CARD")));

        // A patient's file.
        String nationalId = secret("national ID", PatientFixtures.nationalId(1978));
        String arabicId = secret("national ID in Arabic digits", PatientFixtures.toArabicDigits(nationalId));
        String name = secret("patient's name", "سعاد الششتاوي");
        String mobile = secret("patient's mobile", "01127394618");
        Map<String, Object> registration1 = PatientFixtures.byNationalId(nationalId, name, mobile);
        long patient = post(201, desk, "/patients", registration1).json().get("id").asLong();
        post(200, desk, "/patients/lookup", Map.of("national_id", arabicId));
        send(400, "GET", desk, "/patients/search?q=" + nationalId, null);
        get(200, desk, "/patients/search?q=" + encode(name) + "&phone=" + mobile);
        send(200, "PATCH", desk, "/patients/" + patient, json(Map.of(
                "address", secret("address", "9 Corniche Street, Rosetta"),
                "emergency_contact_name", secret("contact's name", "Wagdy Elshishtawy"),
                "emergency_contact_phone", secret("contact's mobile", "01237394619"))));

        // Allergies.
        String allergies = "/patients/" + patient + "/allergies";
        Map<String, Object> allergy = Map.of("substance", secret("allergy", "Sulfasalazine"),
                "reaction", secret("reaction", "تورم في الوش"));
        post(201, doctor, allergies, allergy);
        post(409, doctor, allergies, allergy);
        send(400, "POST", doctor, allergies, "{\"substance\": \"" + secret("unsaved allergy", "Carbamazepine") + "\", ");
        long line = get(200, doctor, allergies).json().get("allergies").get(0).get("id").asLong();
        Map<String, Object> correction = Map.of("substance", secret("corrected allergy", "Trimethoprim"),
                "reason", secret("correction's reason", "The box was in her bag"));
        post(201, doctor, "/allergies/" + line + "/correct", correction);
        post(409, doctor, "/allergies/" + line + "/correct", correction);
        long newLine = get(200, doctor, allergies).json().get("allergies").get(0).get("id").asLong();
        post(200, doctor, "/allergies/" + newLine + "/remove",
                Map.of("reason", secret("removal's reason", "Tested at the allergy unit")));

        // Appointments: someone who phones, comes and is registered.
        long doctorId = get(200, desk, "/appointments/doctors").json().get(0).get("id").asLong();
        String day = new ClinicDay().today().toString();
        Map<String, Object> booking = Map.of("doctor_id", doctorId, "day", day,
                "full_name", secret("caller's name", "Farida Elmasry"), "phone", secret("caller's mobile", "01527394620"),
                "note", secret("booking's note", "Asks about the lump"));
        long appointment = post(201, desk, "/appointments", booking).json().get("id").asLong();
        post(409, desk, "/appointments", booking);
        send(400, "POST", desk, "/appointments", json(Map.of("doctor_id", doctorId, "day", day, "phone", "1",
                "full_name", secret("unsaved caller", "Bassant Elkholy"))));
        post(409, desk, "/appointments/" + appointment + "/status", Map.of("version", 1, "to", "WAITING"));
        post(200, desk, "/appointments/" + appointment + "/status",
                Map.of("version", 1, "to", "WAITING", "patient_id", patient));
        get(200, doctor, "/appointments?doctor_id=" + doctorId);
        post(409, desk, "/appointments/arrivals", Map.of("doctor_id", doctorId, "patient_id", patient));
        post(200, doctor, "/appointments/call-next", Map.of("doctor_id", doctorId));

        // Visits.
        long visit = post(201, doctor, "/patients/" + patient + "/visits", Map.of(
                "diagnosis", secret("diagnosis", "Psoriatic arthropathy"),
                "notes", secret("notes", "ألم في المفاصل من شهرين"))).json().get("id").asLong();
        long corrected = post(201, doctor, "/visits/" + visit + "/amend", Map.of(
                "diagnosis", secret("amended diagnosis", "Gouty tophus"),
                "amendment_reason", secret("amendment", "Uric acid result arrived"))).json().get("id").asLong();
        long mistake = post(201, doctor, "/patients/" + patient + "/visits", Map.of("diagnosis", "Psoriatic arthropathy"))
                .json().get("id").asLong();
        post(200, admin, "/visits/" + mistake + "/void", Map.of("reason", secret("void reason", "Belongs to her sister")));

        // The patient's portal.
        post(200, desk, "/patients/" + patient + "/portal-access/card-check", Map.of("national_id", nationalId));
        String patientEmail = email("patient");
        String patientPassword = secret("patient's password", "Patient-password-1");
        String setup = tokenIn(post(200, doctor, "/patients/" + patient + "/portal-access/setup-link", null),
                "setup_link");
        signIn("/portal/auth/setup", Map.of("token", setup, "email", patientEmail, "password", patientPassword));
        Session portal = signIn("/portal/auth/login", Map.of("email", patientEmail, "password", patientPassword));
        for (String page : List.of("/portal/me", "/portal/visits", "/portal/visits/" + visit, "/portal/access-log",
                "/portal/allergies",
                "/portal/history.pdf?lang=AR")) {
            get(200, portal, page);
        }
        post(201, portal, "/portal/visits/" + corrected + "/dispute", Map.of("reason", "ATTENDED_BUT_CONTENT_WRONG",
                "detail", secret("report", "It was my left knee")));
        get(200, admin, "/clinic/disputes");
        post(201, doctor, "/visits/" + corrected + "/dispute/responses",
                Map.of("body", secret("answer to the report", "Corrected after the X-ray")));

        // The patient's record from another clinic: asked for, opened, agreed to, read, stopped.
        otherClinicOfThePatient(patientEmail, nationalId, name, mobile);
        String share = "/patients/" + patient + "/record-share";
        String shareToken = tokenIn(post(201, doctor, share + "/requests", null), "share_link");
        post(400, portal, "/portal/record-shares/open", Map.of("token", shareToken + "x", "language", "AR"));
        send(400, "POST", portal, "/portal/record-shares/agree", "{\"token\": \"" + shareToken + "\", ");
        send(400, "POST", portal, "/portal/record-shares/open", json(Map.of("token", shareToken, "language", shareToken)));
        JsonNode offer = post(200, portal, "/portal/record-shares/open", Map.of("token", shareToken, "language", "AR")).json();
        long agreed = post(201, portal, "/portal/record-shares/agree", Map.of("token", shareToken,
                "clinic_ids", List.of(offer.get("clinics").get(0).get("id").asLong()),
                "consent_version", offer.get("consent").get("version").asString(), "language", "AR")).json().get("id").asLong();
        assertThat(get(200, doctor, share + "/record").text()).contains(secrets.get("other clinic's diagnosis"));
        get(200, portal, "/portal/record-shares");
        post(204, portal, "/portal/record-shares/" + agreed + "/stop", null);
        get(404, doctor, share + "/record");
        String secondShare = tokenIn(post(201, doctor, share + "/requests", null), "share_link");
        post(204, portal, "/portal/record-shares/refuse", Map.of("token", secondShare));

        // The administrator confirms an email, forgets the password and chooses another.
        post(204, admin, "/me/email-code", null);
        String code = find("\\b[0-9]{6}\\b", mail.to(adminEmail).getLast().text());
        post(400, admin, "/me/email-code/confirm", Map.of("code", secret("wrong code",
                code.equals("840173") ? "840174" : "840173")));
        post(204, admin, "/me/email-code/confirm", Map.of("code", secret("email code", code)));
        post(202, null, "/auth/forgot-password", Map.of("facility_id", clinic, "email", adminEmail));
        for (int tries = 0; tries < 200 && mail.to(adminEmail).size() < 2; tries++) {
            Thread.sleep(50);
        }
        String reset = secret("reset token", find("(?<=token=)[A-Za-z0-9_-]+", mail.to(adminEmail).getLast().text()));
        String newPassword = secret("new password", "Administrator-pass-2");
        post(204, null, "/auth/reset-password", Map.of("token", reset, "password", newPassword));
        admin = staffSignIn(adminEmail, newPassword);

        // --- Mistakes ---

        // Someone who is registered already, with the ID and with only the name.
        post(409, desk, "/patients", registration1);
        String secondId = secret("second national ID", PatientFixtures.nationalId(1979));
        post(409, desk, "/patients", PatientFixtures.byNationalId(secondId, name, mobile));
        // The same person at two desks at once.
        Map<String, Object> second = PatientFixtures.byNationalId(secondId,
                secret("second patient's name", "Ramy Elgohary"), secret("second mobile", "01027394620"));
        CompletableFuture<HttpResponse<byte[]>> one = http.sendAsync(request("POST", desk, "/patients", json(second)),
                HttpResponse.BodyHandlers.ofByteArray());
        CompletableFuture<HttpResponse<byte[]>> two = http.sendAsync(request("POST", desk, "/patients", json(second)),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(List.of(one.get().statusCode(), two.get().statusCode())).containsExactlyInAnyOrder(201, 409);

        // A wrong password until the login is locked. No account has this one.
        for (int i = 0; i < 6; i++) {
            Answer refused = send(0, "POST", null, "/auth/login", json(Map.of("facility_id", clinic,
                    "email", nurseEmail, "password", secret("wrong password", "Not-the-password-9"))));
            assertThat(refused.status()).isIn(401, 423, 429);
        }
        // A national ID with a wrong digit, broken JSON around a diagnosis, a field nobody knows, a wrong type.
        String mistyped = secret("mistyped ID", nationalId.substring(0, 13) + (nationalId.charAt(13) - '0' + 1) % 10);
        post(404, desk, "/patients/lookup", Map.of("national_id", mistyped));
        String impossible = secret("impossible ID", "2781350" + nationalId.substring(7));
        post(400, desk, "/patients", PatientFixtures.byNationalId(impossible, name, mobile));
        String unsaved = secret("unsaved diagnosis", "Latent syphilis");
        String visits = "/patients/" + patient + "/visits";
        send(400, "POST", doctor, visits, "{\"diagnosis\": \"" + unsaved + "\", \"notes\": ");
        send(400, "POST", doctor, visits, "{\"diagnosis\": \"" + unsaved + "\", \"" + mobile + "\": \"" + unsaved + "\"}");
        send(400, "POST", doctor, visits, "{\"diagnosis\": \"Flu\", \"visit_datetime\": \"" + unsaved + "\"}");
        send(400, "POST", doctor, visits, "{\"diagnosis\": \"Flu\"} \"" + unsaved + "\"");
        send(400, "GET", desk, "/patients/" + encode(name), null);
        // A file of another clinic, and an address that isn't there.
        long elsewhere = PlatformFixtures.completeFacility(jdbc, "VERIFIED");
        long theirFile = new PatientFixtures(null, mapper, jdbc, names, null)
                .insert(elsewhere, 1, secret("other clinic's patient", "Fawzy Tadros"), "01527394621", "M");
        get(404, desk, "/patients/" + theirFile);
        send(0, "GET", desk, "/" + encode(name) + "/" + nationalId, null);

        // Two patients choose the same email at the same moment, so the database refuses the second.
        long ramy = jdbc.queryForObject("SELECT id FROM patient WHERE facility_id = ? AND phone = '01027394620'",
                Long.class, clinic);
        emailTakenMeanwhile(desk, doctor, ramy, secondId, patientEmail);

        LoggerFactory.getLogger(LogPrivacyIT.class).info(MARK);
        String logged = output.getAll();
        assertThat(logged.contains(MARK)).as("the output is captured, Arabic too").isTrue();
        assertThat(logged.contains("ux_patient_account_email")).as("the database's refusal was logged").isTrue();
        assertThat(secrets).hasSizeGreaterThan(50);
        List<String> leaked = new ArrayList<>();
        secrets.forEach((what, value) -> {
            // A number stands alone: six digits can also be part of a time or an address.
            if (Pattern.compile("(?<![0-9A-Za-z.])" + Pattern.quote(value) + "(?![0-9A-Za-z])").matcher(logged).find()) {
                leaked.add(what);
            }
        });
        assertThat(leaked).as("what the output holds").isEmpty();
    }

    /** The same person at a second clinic, linked to the same account, with a visit there. */
    private void otherClinicOfThePatient(String patientEmail, String nationalId, String name, String mobile) {
        StaffFixtures staff = new StaffFixtures(jdbc);
        long there = PlatformFixtures.completeFacility(jdbc, "VERIFIED");
        StaffFixtures.Member doctor = staff.active(there, StaffType.DOCTOR);
        long file = new PatientFixtures(null, mapper, jdbc, names, null).insert(there, 1, name, mobile, "F");
        jdbc.update("UPDATE patient SET person_id = (SELECT person_id FROM patient_account WHERE email = ?) WHERE id = ?",
                patientEmail, file);
        jdbc.update("INSERT INTO patient_account_link (patient_account_id, facility_id, patient_id, linked_by_staff_role_id) "
                + "SELECT id, ?, ?, ? FROM patient_account WHERE email = ?", there, file, doctor.grantId(), patientEmail);
        jdbc.update("INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, diagnosis) "
                + "VALUES (?, ?, ?, now(), ?)", there, file, doctor.userId(), secret("other clinic's diagnosis", "Sarcoidosis"));
    }

    /** The first patient's account takes {@code email} in a transaction that ends while the second waits for it. */
    private void emailTakenMeanwhile(Session desk, Session doctor, long patient, String nationalId, String first)
            throws Exception {
        post(200, desk, "/patients/" + patient + "/portal-access/card-check", Map.of("national_id", nationalId));
        String setup = tokenIn(post(200, doctor, "/patients/" + patient + "/portal-access/setup-link", null),
                "setup_link");
        String email = email("second patient");
        ExecutorService browser = Executors.newSingleThreadExecutor();
        try {
            var waiting = new TransactionTemplate(transactions).execute(tx -> {
                assertThat(jdbc.update("UPDATE patient_account SET email = ? WHERE email = ?", email, first)).isOne();
                var answer = browser.submit(() -> post(409, null, "/portal/auth/setup", Map.of("token", setup,
                        "email", email, "password", secret("second patient's password", "Patient-password-2"))));
                try {
                    for (int tries = 0; tries < 400 && jdbc.queryForObject(
                            "SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) == 0; tries++) {
                        Thread.sleep(50);
                    }
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return answer;
            });
            assertThat(waiting.get(30, TimeUnit.SECONDS).json().get("code").asString()).isEqualTo("PORTAL_EMAIL_TAKEN");
        } finally {
            browser.shutdownNow();
        }
    }

    // --- people --------------------------------------------------------------------------------

    private Session hire(Session admin, String role, String name, Map<String, Object> as) throws Exception {
        String email = email(role);
        String password = secret(role + "'s password", role + "-password-1");
        accept(invite(admin, email, secret(role + "'s name", name), as), password);
        return staffSignIn(email, password);
    }

    private JsonNode invite(Session admin, String email, String name, Map<String, Object> as) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(as);
        body.put("full_name", name);
        body.put("email", email);
        Answer invited = post(201, admin, "/users/invite", body);
        tokenIn(invited, "invite_url");
        return invited.json();
    }

    private void accept(JsonNode invited, String password) throws Exception {
        signIn("/auth/accept-invite", Map.of("password", password,
                "token", secret("invite token " + secrets.size(), invited.get("invite_url").asString().split("token=")[1])));
    }

    private Session staffSignIn(String email, String password) throws Exception {
        return signIn("/auth/login", Map.of("facility_id", clinic, "email", email, "password", password));
    }

    /** Signs in, and keeps both the access token and the cookie among the secrets. */
    private Session signIn(String path, Map<String, Object> body) throws Exception {
        HttpResponse<byte[]> answer = http.send(request("POST", null, path, json(body)),
                HttpResponse.BodyHandlers.ofByteArray());
        String text = new String(answer.body(), StandardCharsets.UTF_8);
        assertThat(answer.statusCode()).as("%s: %s", path, text).isEqualTo(200);
        for (String cookie : answer.headers().allValues("set-cookie")) {
            String value = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
            if (!value.isEmpty()) {
                secret("refresh cookie " + secrets.size(), value);
            }
        }
        return new Session(secret("access token " + secrets.size(), mapper.readTree(text).get("token").asString()));
    }

    private String email(String who) {
        return secret(who + "'s email", who.replace(' ', '-') + "-" + UUID.randomUUID() + "@example.test");
    }

    private String secret(String what, String value) {
        synchronized (secrets) {
            secrets.put(what, value);
        }
        return value;
    }

    private String tokenIn(Answer answer, String field) {
        return secret("link token " + secrets.size(), answer.json().get(field).asString().split("token=")[1]);
    }

    private static String find(String pattern, String text) {
        Matcher found = Pattern.compile(pattern).matcher(text);
        assertThat(found.find()).as(pattern).isTrue();
        return found.group();
    }

    // --- HTTP ----------------------------------------------------------------------------------

    private Answer post(int expected, Session who, String path, Map<String, Object> body) throws Exception {
        return send(expected, "POST", who, path, body == null ? null : json(body));
    }

    private Answer get(int expected, Session who, String path) throws Exception {
        return send(expected, "GET", who, path, null);
    }

    /** {@code expected} 0 takes any answer. */
    private Answer send(int expected, String method, Session who, String path, String body) throws Exception {
        HttpResponse<byte[]> answer = http.send(request(method, who, path, body), HttpResponse.BodyHandlers.ofByteArray());
        String text = new String(answer.body(), StandardCharsets.UTF_8);
        if (expected != 0) {
            assertThat(answer.statusCode()).as("%s %s: %s", method, path, text).isEqualTo(expected);
        }
        boolean isJson = answer.headers().firstValue("content-type").orElse("").contains("json");
        return new Answer(answer.statusCode(), isJson ? mapper.readTree(text) : null, text);
    }

    private HttpRequest request(String method, Session who, String path, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + API + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", "application/json");
        if (who != null) {
            request.header("Authorization", "Bearer " + who.token());
        }
        return request.build();
    }

    private String json(Map<String, Object> body) throws Exception {
        return mapper.writeValueAsString(body);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
