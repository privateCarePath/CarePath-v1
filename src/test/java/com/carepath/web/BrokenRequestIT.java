package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import com.carepath.domain.StaffType;
import com.carepath.security.JwtService;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A request that is broken is the sender's fault: it gets a 4xx in the usual error shape, and leaves no error in the
 * log. Most of these need no sign-in, so otherwise anyone could fill the operator's log. Over a plain socket, because
 * an HTTP client refuses to send most of them.
 */
@ExtendWith(OutputCaptureExtension.class)
class BrokenRequestIT extends IntegrationTest {

    private static final String FORM = "Content-Type: application/x-www-form-urlencoded";
    private static final String UPLOAD = "Content-Type: multipart/form-data";

    @LocalServerPort
    private int port;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JwtService jwtService;

    private String signedIn;

    @BeforeEach
    void signIn() {
        StaffFixtures staff = new StaffFixtures(jdbc);
        StaffFixtures.Member doctor = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        signedIn = "Authorization: Bearer " + jwtService.issueStaff(doctor.userId(), doctor.facilityId(),
                doctor.personId(), Set.of(StaffType.DOCTOR), 0);
    }

    @Test
    void anUpload_isNotAccepted_whateverItsShape(CapturedOutput output) throws Exception {
        String part = "--x\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n";
        String tooBig = part + "a".repeat(1_100_000) + "\r\n--x--\r\n";

        assertError(send("POST /api/v1/auth/login", "", UPLOAD), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertError(send("POST /api/v1/auth/login", part, UPLOAD + "; boundary=x"), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertError(send("POST /api/v1/auth/login", tooBig, UPLOAD + "; boundary=x"), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertError(send("PUT /api/v1/me/licence", part, UPLOAD, signedIn), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertNoErrorIn(output);
    }

    @Test
    void anUploadHeaderOnARequestWithoutABody_changesNothing(CapturedOutput output) throws Exception {
        assertThat(send("GET /api/v1/health", "", UPLOAD).status()).isEqualTo(200);
        assertThat(send("GET /actuator/health", "", UPLOAD).status()).isEqualTo(200);
        assertError(send("GET /api/v1/nope", "", UPLOAD, signedIn), 404, "NOT_FOUND");
        assertNoErrorIn(output);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUT", "PATCH", "DELETE"})
    void aFormWithABrokenValue_isRefusedLikeAnyOther(String method, CapturedOutput output) throws Exception {
        assertError(send(method + " /nope", "a=%zz", FORM), 401, "UNAUTHORIZED");
        assertError(send(method + " /api/v1/auth/login", "a=%zz", FORM), 401, "UNAUTHORIZED");
        assertNoErrorIn(output);
        assertThat(output.getAll()).doesNotContain("%zz").doesNotContain("\"zz\"");
    }

    @Test
    void aFormWhereJsonIsExpected_isNotAccepted(CapturedOutput output) throws Exception {
        assertError(send("PUT /api/v1/me/licence", "a=%zz", FORM, signedIn), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertError(send("POST /api/v1/patients", "a=1", FORM, signedIn), 415, "UNSUPPORTED_MEDIA_TYPE");
        assertError(send("POST /api/v1/patients", "a%00b=1", FORM, signedIn), 400, "MALFORMED_REQUEST");
        assertNoErrorIn(output);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/xml", "text/html", "application/pdf"})
    void anError_isJson_whateverTheSenderAsksFor(String accept, CapturedOutput output) throws Exception {
        String wants = "Accept: " + accept;

        assertError(send("POST /api/v1/auth/refresh", "", wants), 401, "INVALID_REFRESH_TOKEN");
        assertError(send("POST /api/v1/portal/auth/refresh", "", wants), 401, "INVALID_REFRESH_TOKEN");
        assertError(send("POST /api/v1/platform/auth/refresh", "", wants), 401, "INVALID_REFRESH_TOKEN");
        assertError(send("POST /api/v1/auth/login", "{\"email\":\"\"}", "Content-Type: application/json", wants),
                400, "VALIDATION_ERROR");
        assertError(send("GET /api/v1/patients/search?q=Mona", "", wants, signedIn), 400, "INVALID_PATIENT_SEARCH");
        assertNoErrorIn(output);
    }

    /** Spring decodes a cookie before the controller sees it, and fails on this one. */
    @ParameterizedTest
    @CsvSource({"/api/v1/auth, carepath_refresh", "/api/v1/portal/auth, carepath_portal_refresh",
            "/api/v1/platform/auth, carepath_platform_refresh"})
    void aBrokenSignInCookie_isAnUnknownOne(String path, String cookie, CapturedOutput output) throws Exception {
        String broken = "Cookie: " + cookie + "=a%zz";

        assertError(send("POST " + path + "/refresh", "", broken), 401, "INVALID_REFRESH_TOKEN");
        Answer signedOut = send("POST " + path + "/logout", "", broken);
        assertThat(signedOut.status()).isBetween(200, 204);
        assertThat(signedOut.head()).contains("Set-Cookie: " + cookie + "=;").contains("Max-Age=0");
        assertNoErrorIn(output);
    }

    /** The caller is gone in the middle of the body: a closed tab, a lost network, or on purpose. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/facilities/search", "/api/v1/auth/reset-password", "/api/v1/portal/auth/setup"})
    void aCallerWhoLeaves_isNotAnError(String address, CapturedOutput output) throws Exception {
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        logging.setLogLevel(GlobalExceptionHandler.class.getName(), LogLevel.DEBUG);
        try (Socket socket = new Socket("localhost", port)) {
            socket.getOutputStream().write(("POST " + address + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: "
                    + "application/json\r\nTransfer-Encoding: chunked\r\n\r\n5\r\n{\"a\":\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            Thread.sleep(200);
            socket.setSoLinger(true, 0); // closing now resets the connection
        }
        try {
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(
                    () -> assertThat(output.getAll()).contains("The caller left before the answer"));
            assertNoErrorIn(output);
        } finally {
            logging.setLogLevel(GlobalExceptionHandler.class.getName(), null);
        }
    }

    private record Answer(int status, String head, String body) {
    }

    private Answer send(String methodAndAddress, String body, String... headers) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write((methodAndAddress + " HTTP/1.0\r\nHost: localhost\r\nContent-Length: "
                    + bytes.length + "\r\n" + String.join("\r\n", headers) + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(bytes);
            String[] answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                    .split("\r\n\r\n", 2);
            return new Answer(Integer.parseInt(answer[0].split(" ")[1]), answer[0], answer[1]);
        }
    }

    private void assertError(Answer answer, int status, String code) {
        assertThat(answer.status()).as(answer.body()).isEqualTo(status);
        assertThat(answer.head()).contains("Content-Type: application/json");
        JsonNode body = mapper.readTree(answer.body());
        assertThat(body.path("code").asString("")).isEqualTo(code);
        assertThat(body.path("status").asInt(0)).isEqualTo(status);
    }

    private static void assertNoErrorIn(CapturedOutput output) {
        assertThat(output.getAll()).doesNotContain(" ERROR ").doesNotContain("threw exception");
    }
}
