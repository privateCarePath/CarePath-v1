package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** V19: a doctor's licence requests, and the operator's decisions on them. */
class V19DoctorLicenceIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Value("${spring.datasource.url}")
    String url;
    @Value("${spring.datasource.username}")
    String username;
    @Value("${spring.datasource.password}")
    String password;

    StaffFixtures staff;
    StaffFixtures.Member doctor;

    @BeforeEach
    void anUncheckedDoctor() {
        staff = new StaffFixtures(jdbc);
        doctor = staff.uncheckedDoctor(staff.verifiedClinic());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "VERIFIED"})
    void twoOpenRequestsOfOneLogin_areRefused(String first) {
        staff.licence(doctor, first, "204417");
        assertThatThrownBy(() -> staff.licence(doctor, "PENDING", "204418"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ux_doctor_licence_open");
    }

    @ParameterizedTest
    @ValueSource(strings = {"REJECTED", "WITHDRAWN", "REPLACED"})
    void aClosedRequest_leavesRoomForAnother(String first) {
        staff.licence(doctor, first, "204417");
        assertThat(staff.licence(doctor, "PENDING", "204417")).isPositive();
    }

    @Test
    void theKeyIgnoresSpellings() {
        long id = staff.licence(doctor, "PENDING", "٢٠٤ ٤١٧-a");
        assertThat(jdbc.queryForObject("SELECT number_key FROM doctor_licence WHERE id = ?", String.class, id))
                .isEqualTo("204417A");
    }

    @ParameterizedTest
    @ValueSource(strings = {"12", "29001011234567", "2900101 1234567", "20#417", "--- "})
    void aKeyThatIsNoRegistrationNumber_isRefused(String number) {
        assertThatThrownBy(() -> staff.licence(doctor, "PENDING", number))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_doctor_licence_number");
    }

    @ParameterizedTest
    @ValueSource(strings = {"REJECTED", "WITHDRAWN"})
    void aRefusedRequest_needsAReason(String state) {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO doctor_licence (clinic_id, app_user_id, syndicate, number, "
                + "state, decided_at) VALUES (?, ?, 'DOCTORS', '204417', ?, now())", doctor.facilityId(),
                doctor.userId(), state))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_doctor_licence_decided");
    }

    @Test
    void aLicenceDecision_namesItsRequest() {
        long id = staff.licence(doctor, "PENDING", "204417");
        audit("DOCTOR_VERIFY", id);
        assertThatThrownBy(() -> audit("DOCTOR_VERIFY", null)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("platform_admin_audit_log_names_licence");
        assertThatThrownBy(() -> audit("VERIFY", id)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("platform_admin_audit_log_names_licence");
    }

    @Test
    void anExistingDoctor_isNotVerified_andTheOperatorsHistoryStays() {
        String name = "before_v19_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE DATABASE " + name);
        try {
            var old = new DriverManagerDataSource(url.replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1"), username, password);
            Flyway.configure().dataSource(old).target("18").load().migrate();
            JdbcTemplate db = new JdbcTemplate(old);
            StaffFixtures before = new StaffFixtures(db);
            StaffFixtures.Member someone = before.active(before.verifiedClinic(), StaffType.DOCTOR);
            db.update("INSERT INTO platform_admin_audit_log (action) VALUES ('LOGIN_FAILED')");

            Flyway.configure().dataSource(old).load().migrate();

            assertThat(db.queryForObject("SELECT count(*) FROM doctor_licence", Long.class)).isZero();
            assertThat(before.status(someone.grantId())).isEqualTo("ACTIVE");
            assertThat(db.queryForMap("SELECT action, doctor_licence_id FROM platform_admin_audit_log"))
                    .containsEntry("action", "LOGIN_FAILED").containsEntry("doctor_licence_id", null);
        } finally {
            jdbc.execute("DROP DATABASE " + name + " WITH (FORCE)");
        }
    }

    private void audit(String action, Long licenceId) {
        jdbc.update("INSERT INTO platform_admin_audit_log (platform_admin_id, facility_id, action, doctor_licence_id) "
                + "VALUES (?, ?, ?, ?)", PlatformFixtures.seededAdminId(jdbc), doctor.facilityId(), action, licenceId);
    }
}
