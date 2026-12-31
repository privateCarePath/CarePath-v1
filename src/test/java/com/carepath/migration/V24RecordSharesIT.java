package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** V24: what a patient agreed to share, append-only (SHR-5). */
class V24RecordSharesIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Value("${spring.datasource.url}")
    String url;
    @Value("${spring.datasource.username}")
    String username;
    @Value("${spring.datasource.password}")
    String password;

    private Member doctor;
    private long patient;
    private long account;

    @BeforeEach
    void setUp() {
        StaffFixtures staff = new StaffFixtures(jdbc);
        doctor = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        patient = patient(jdbc, doctor.facilityId());
        account = jdbc.queryForObject("INSERT INTO patient_account (person_id) SELECT person_id FROM patient WHERE id = ? "
                + "RETURNING id", Long.class, patient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"record_share", "record_share_clinic", "record_share_end"})
    void whatWasAgreedCantBeChangedOrDeleted(String table) {
        long share = share(request(doctor, patient));
        clinic(share, doctor.facilityId(), link(patient, doctor));
        end(share, "STOPPED");
        String column = table.equals("record_share") ? "consent_version = 'x'" : table.equals("record_share_end")
                ? "reason = 'REPLACED'" : "facility_id = facility_id";
        assertThatThrownBy(() -> jdbc.update("UPDATE " + table + " SET " + column))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM " + table))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThat(privilege(table, "SELECT")).isTrue();
        assertThat(privilege(table, "INSERT")).isTrue();
        assertThat(privilege(table, "UPDATE")).isFalse();
        assertThat(privilege(table, "DELETE")).isFalse();
    }

    @Test
    void aRequestCanBeClosedByTheApp_butNotDeleted() {
        assertThat(privilege("record_share_request", "UPDATE")).isTrue();
        assertThat(privilege("record_share_request", "DELETE")).isFalse();
    }

    @Test
    void oneShareForARequest_andOneEndForAShare() {
        long request = request(doctor, patient);
        long share = share(request);
        refused("ux_record_share_request", () -> share(request));
        end(share, "STOPPED");
        refused("record_share_end_pkey", () -> end(share, "REPLACED"));
        refused("ck_record_share_end_reason", () -> end(share(request(doctor, patient)), "EXPIRED"));
    }

    @Test
    void oneOpenRequestForADoctorAndAFile() {
        long first = request(doctor, patient, false);
        refused("ux_record_share_request_open", () -> request(doctor, patient, false));
        jdbc.update("UPDATE record_share_request SET replaced_at = now() WHERE id = ?", first);
        request(doctor, patient, false);
        refused("ck_record_share_request_closed_once",
                () -> jdbc.update("UPDATE record_share_request SET used_at = now() WHERE id = ?", first));
    }

    @Test
    void anotherClinicsDoctorFileOrLink_isRefused() {
        StaffFixtures staff = new StaffFixtures(jdbc);
        Member other = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        long theirs = patient(jdbc, other.facilityId());
        refused("fk_record_share_request_patient", () -> request(doctor, theirs));
        refused("fk_record_share_request_doctor",
                () -> request(new Member(doctor.facilityId(), 0, other.userId(), doctor.grantId(), StaffType.DOCTOR), patient));
        long share = share(request(doctor, patient));
        long link = link(theirs, other);
        refused("fk_record_share_clinic_link", () -> clinic(share, doctor.facilityId(), link));
    }

    @Test
    void itRunsOnADatabaseWithData() {
        String name = "before_v24_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE DATABASE " + name);
        try {
            var old = new DriverManagerDataSource(url.replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1"), username, password);
            Flyway.configure().dataSource(old).target("23").load().migrate();
            JdbcTemplate db = new JdbcTemplate(old);
            StaffFixtures before = new StaffFixtures(db);
            Member someone = before.active(before.verifiedClinic(), StaffType.DOCTOR);
            long file = patient(db, someone.facilityId());

            Flyway.configure().dataSource(old).target("24").load().migrate();

            assertThat(db.queryForObject("SELECT full_name FROM patient WHERE id = ?", String.class, file))
                    .isEqualTo("Mona Ali");
            assertThat(db.queryForObject("SELECT count(*) FROM record_share", Integer.class)).isZero();
        } finally {
            jdbc.execute("DROP DATABASE " + name + " WITH (FORCE)");
        }
    }

    // ------------------------------------------------------------------

    private static void refused(String constraint, ThrowingCallable insert) {
        assertThatThrownBy(insert).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    private long request(Member by, long patientId) {
        return request(by, patientId, true);
    }

    private long request(Member by, long patientId, boolean used) {
        return jdbc.queryForObject("INSERT INTO record_share_request (facility_id, patient_id, app_user_id, staff_role_id, "
                        + "doctor_licence_id, doctor_credential_version, token_hash, expires_at, used_at) VALUES (?, ?, ?, ?, "
                        + "(SELECT max(id) FROM doctor_licence), 0, ?, now() + interval '5 minutes', CASE WHEN ? THEN now() END) "
                        + "RETURNING id", Long.class, by.facilityId(), patientId, by.userId(), by.grantId(),
                "hash-" + UUID.randomUUID(), used);
    }

    private long share(long request) {
        return jdbc.queryForObject("INSERT INTO record_share (request_id, patient_account_id, credential_version, facility_id, "
                + "patient_id, app_user_id, staff_role_id, doctor_licence_id, "
                + "doctor_credential_version, consent_version, consent_language, expires_at) "
                + "SELECT id, ?, 0, facility_id, patient_id, app_user_id, staff_role_id, doctor_licence_id, "
                + "doctor_credential_version, 'draft-1', 'AR', "
                + "now() + interval '1 day' FROM record_share_request WHERE id = ? RETURNING id", Long.class, account, request);
    }

    private void clinic(long share, long clinic, long link) {
        jdbc.update("INSERT INTO record_share_clinic (share_id, facility_id, patient_account_link_id) VALUES (?, ?, ?)", share,
                clinic, link);
    }

    private void end(long share, String reason) {
        jdbc.update("INSERT INTO record_share_end (share_id, reason) VALUES (?, ?)", share, reason);
    }

    private long link(long patientId, Member by) {
        return jdbc.queryForObject("INSERT INTO patient_account_link (patient_account_id, patient_id, facility_id, "
                + "linked_by_staff_role_id) VALUES (?, ?, ?, ?) RETURNING id", Long.class, account, patientId, by.facilityId(),
                by.grantId());
    }

    private static long patient(JdbcTemplate db, long facility) {
        long person = db.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
        return db.queryForObject("INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name, "
                + "normalized_full_name, phone) VALUES (?, ?, 1, 'NATIONAL_ID', 'Mona Ali', 'mona ali', '01001234567') "
                + "RETURNING id", Long.class, facility, person);
    }

    private boolean privilege(String table, String what) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT has_table_privilege('carepath_app', ?, ?)", Boolean.class,
                table, what));
    }
}
