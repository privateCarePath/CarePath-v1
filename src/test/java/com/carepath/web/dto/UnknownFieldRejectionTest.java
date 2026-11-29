package com.carepath.web.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;

/**
 * Every request type that carries {@code @JsonIgnoreProperties(ignoreUnknown = false)}
 * must actually reject an unrecognised field: birth date, sex and birth
 * governorate above all, since those are derived from the national ID and must
 * never be accepted from a client.
 *
 * <p>That guarantee is not automatic. Spring's autoconfigured {@code ObjectMapper}
 * disables {@code DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES} mapper-wide by
 * default, and a class-level {@code @JsonIgnoreProperties(ignoreUnknown = false)}
 * does not turn strictness back on against that disabled mapper feature. The
 * annotation is a dead letter until
 * {@code spring.jackson.deserialization.fail-on-unknown-properties: true} in
 * {@code application.yml} re-enables it. This test targets the real autoconfigured
 * bean so a future revert of that property fails fast, without Docker.
 *
 * <p>Ported from legacy; the legacy cases ran against the real request DTOs,
 * which port with their phases. Here the same nine rejections run against the
 * test-only DTOs below, which have the same shape (snake_case, annotated
 * {@code ignoreUnknown = false}).
 */
@JsonTest
class UnknownFieldRejectionTest {

    @JsonIgnoreProperties(ignoreUnknown = false)
    record RegisterPatientRequest(String identifierType, String identifierValue, String fullName) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    record UpdatePatientRequest(String fullName, String address) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    record PatientRegisterRequest(String nationalId, String fullName, String email, String phone, String password) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    record StaffSignupRequest(String nationalId, String fullName, String phone, String email, String password,
                              Long requestedClinicId, String requestedStaffType) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    record AdminRegistration(String fullName, String email, String password) {
    }

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void theAutoconfiguredMapperFailsOnUnknownProperties() {
        assertThat(objectMapper.getDeserializationConfig()
                .isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)).isTrue();
    }

    @Test
    void registerPatientRequest_rejectsBirthDate() {
        assertRejects(RegisterPatientRequest.class, "birth_date",
                "{\"identifier_type\":\"NATIONAL_ID\",\"identifier_value\":\"29805120123448\","
                        + "\"full_name\":\"Mona Ali\",\"birth_date\":\"1998-05-12\"}");
    }

    @Test
    void registerPatientRequest_rejectsGender() {
        assertRejects(RegisterPatientRequest.class, "gender",
                "{\"identifier_type\":\"NATIONAL_ID\",\"identifier_value\":\"29805120123448\","
                        + "\"full_name\":\"Mona Ali\",\"gender\":\"F\"}");
    }

    @Test
    void updatePatientRequest_rejectsBirthGovernorate() {
        assertRejects(UpdatePatientRequest.class, "birth_governorate",
                "{\"full_name\":\"Mona Ali\",\"birth_governorate\":\"Aswan\"}");
    }

    @Test
    void updatePatientRequest_rejectsNationalId() {
        assertRejects(UpdatePatientRequest.class, "national_id",
                "{\"national_id\":\"29805120123448\",\"address\":\"1 Test Street\"}");
    }

    @Test
    void patientRegisterRequest_rejectsGovernorate() {
        assertRejects(PatientRegisterRequest.class, "governorate",
                "{\"national_id\":\"29805120123448\",\"full_name\":\"Mona Ali\","
                        + "\"email\":\"mona@example.test\",\"phone\":\"+201000000000\","
                        + "\"password\":\"portalPass1\",\"governorate\":\"Cairo\"}");
    }

    @Test
    void staffSignupRequest_rejectsDateOfBirth() {
        assertRejects(StaffSignupRequest.class, "date_of_birth",
                "{\"national_id\":\"30511302145678\",\"full_name\":\"Omar Said\","
                        + "\"phone\":\"+201000000000\",\"email\":\"omar@alpha.example\","
                        + "\"password\":\"s3cretPass\",\"requested_clinic_id\":1,"
                        + "\"requested_staff_type\":\"NURSE\",\"date_of_birth\":\"1998-05-12\"}");
    }

    @Test
    void staffSignupRequest_rejectsGender() {
        assertRejects(StaffSignupRequest.class, "gender",
                "{\"national_id\":\"30511302145678\",\"full_name\":\"Omar Said\","
                        + "\"phone\":\"+201000000000\",\"email\":\"omar@alpha.example\","
                        + "\"password\":\"s3cretPass\",\"requested_clinic_id\":1,"
                        + "\"requested_staff_type\":\"NURSE\",\"gender\":\"F\"}");
    }

    @Test
    void adminRegistration_rejectsBirthDate() {
        assertRejects(AdminRegistration.class, "birth_date",
                "{\"full_name\":\"Founder\",\"email\":\"founder@alpha.example\","
                        + "\"password\":\"s3cretPass\",\"birth_date\":\"1998-05-12\"}");
    }

    private void assertRejects(Class<?> type, String field, String json) {
        assertThatThrownBy(() -> objectMapper.readValue(json, type))
                .isInstanceOf(UnrecognizedPropertyException.class)
                .satisfies(ex -> assertThat(((UnrecognizedPropertyException) ex).getPropertyName())
                        .isEqualTo(field));
    }
}
