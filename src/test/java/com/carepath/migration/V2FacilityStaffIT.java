package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V2: person, department, app_user, staff_role and platform_admin_audit_log,
 * with the D12 columns and staff types dropped.
 */
class V2FacilityStaffIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void doctorWithoutSpecialtyIsRejected() {
        Fixture f = fixture();
        assertThatThrownBy(() -> grant(f, "DOCTOR", "ACTIVE", null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_staff_role_doctor_specialty");
        assertThat(grant(f, "DOCTOR", "ACTIVE", "Cardiology", null)).isEqualTo(1);
    }

    @Test
    void rejectedRequiresReason() {
        Fixture f = fixture();
        assertThatThrownBy(() -> grant(f, "NURSE", "REJECTED", null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_staff_role_rejected_reason");
        assertThat(grant(f, "NURSE", "REJECTED", null, "revoked: left the clinic")).isEqualTo(1);
    }

    @Test
    void secondActiveGrantForSameRoleIsRejected() {
        Fixture f = fixture();
        grant(f, "NURSE", "ACTIVE", null, null);
        assertThatThrownBy(() -> grant(f, "NURSE", "ACTIVE", null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_staff_role_active");
        // A different type for the same person and clinic is a separate grant.
        assertThat(grant(f, "ADMIN", "ACTIVE", null, null)).isEqualTo(1);
        // A revoked grant does not block a new one.
        assertThat(grant(f, "RECEPTIONIST", "REJECTED", null, "revoked")).isEqualTo(1);
        assertThat(grant(f, "RECEPTIONIST", "ACTIVE", null, null)).isEqualTo(1);
    }

    @Test
    void secondPendingGrantForSameRoleIsRejected() {
        Fixture f = fixture();
        grant(f, "NURSE", "PENDING", null, null);
        assertThatThrownBy(() -> grant(f, "NURSE", "PENDING", null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_staff_role_pending");
    }

    @Test
    void activeUserNeedsPasswordHash() {
        Fixture f = fixture();
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO app_user (facility_id, person_id, full_name, email, active) VALUES (?, ?, 'A', ?, TRUE)",
                f.facilityId, f.personId, uniqueEmail()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_app_user_active_has_password");
        // An invited (inactive) user carries no password at all.
        assertThat(jdbc.update(
                "INSERT INTO app_user (facility_id, person_id, full_name, email, active) VALUES (?, ?, 'A', ?, FALSE)",
                f.facilityId, f.personId, uniqueEmail())).isEqualTo(1);
    }

    @Test
    void emailMustBeLowerCase() {
        Fixture f = fixture();
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO app_user (facility_id, person_id, full_name, email, active) VALUES (?, ?, 'A', 'Mixed@Example.com', FALSE)",
                f.facilityId, f.personId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_app_user_email_lower");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO platform_admin (email, password_hash) VALUES ('Ops@Example.com', 'x')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_platform_admin_email_lower");
    }

    @Test
    void staffTypeRejectsLabTechnician() {
        Fixture f = fixture();
        for (String type : List.of("LAB_TECHNICIAN", "RADIOLOGIST", "BILLING_OFFICER")) {
            assertThatThrownBy(() -> grant(f, type, "PENDING", null, null))
                    .as(type)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void droppedLegacyColumnsAreAbsent() {
        assertThat(column("app_user", "role")).isFalse();
        assertThat(column("app_user", "license_number")).isFalse();
        for (String c : List.of("syndicate_number", "id_document_id", "requested_staff_type",
                "approved_by_staff_role_id", "approved_at")) {
            assertThat(column("staff_role", c)).as(c).isFalse();
        }
        assertThat(column("person", "capacity_override")).isFalse();
        assertThat(column("person", "national_id_enc")).isTrue();
    }

    @Test
    void nationalIdHashMustBeHex64() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO person (full_name, national_id_hash) VALUES ('P', 'not-a-hash')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_person_national_id_hash_hex");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO person (full_name, national_id_hash) VALUES ('P', ?)", "A".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class);
        String hash = "0123456789abcdef".repeat(4);
        assertThat(jdbc.update("INSERT INTO person (full_name, national_id_hash) VALUES ('P', ?)", hash)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO person (full_name, national_id_hash) VALUES ('Q', ?)", hash))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_person_national_id_hash");
    }

    @Test
    void auditDecisionsNameAdminAndFacility() {
        Fixture f = fixture();
        long admin = jdbc.queryForObject(
                "INSERT INTO platform_admin (email, password_hash) VALUES (?, 'x') RETURNING id", Long.class, uniqueEmail());
        for (String action : List.of("ONBOARD", "VERIFY", "REJECT", "SUSPEND")) {
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO platform_admin_audit_log (platform_admin_id, action) VALUES (?, ?)", admin, action))
                    .as(action)
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.update(
                    "INSERT INTO platform_admin_audit_log (platform_admin_id, facility_id, action) VALUES (?, ?, ?)",
                    admin, f.facilityId, action)).isEqualTo(1);
        }
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO platform_admin_audit_log (action) VALUES ('LOGIN_SUCCEEDED')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update("INSERT INTO platform_admin_audit_log (action) VALUES ('LOGIN_FAILED')")).isEqualTo(1);
    }

    @Test
    void auditLogHasNoUpdate() {
        assertThat(privilege("platform_admin_audit_log", "SELECT")).isTrue();
        assertThat(privilege("platform_admin_audit_log", "INSERT")).isTrue();
        assertThat(privilege("platform_admin_audit_log", "UPDATE")).isFalse();
    }

    @Test
    void platformAdminHasNoUpdate() {
        assertThat(privilege("platform_admin", "SELECT")).isTrue();
        assertThat(privilege("platform_admin", "INSERT")).isTrue();
        assertThat(privilege("platform_admin", "UPDATE")).isFalse();
    }

    @Test
    void mutableTablesAreSelectInsertUpdate() {
        for (String table : List.of("facility", "shedlock", "person", "department", "app_user", "staff_role")) {
            assertThat(privilege(table, "SELECT")).as(table + " SELECT").isTrue();
            assertThat(privilege(table, "INSERT")).as(table + " INSERT").isTrue();
            assertThat(privilege(table, "UPDATE")).as(table + " UPDATE").isTrue();
        }
        for (String seq : List.of("person_id_seq", "department_id_seq", "app_user_id_seq", "staff_role_id_seq",
                "platform_admin_audit_log_id_seq")) {
            assertThat(jdbc.queryForObject("SELECT has_sequence_privilege('carepath_app', ?, 'USAGE')",
                    Boolean.class, seq)).as(seq).isTrue();
        }
    }

    /** No table in the application schema grants DELETE to the app role (A0 carry: every table, not a list). */
    @Test
    void appRoleHasNoDelete() {
        List<String> tables = jdbc.queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'",
                String.class);
        assertThat(tables).contains("facility", "person", "app_user", "staff_role", "platform_admin_audit_log");
        for (String table : tables) {
            assertThat(privilege(table, "DELETE")).as(table + " DELETE").isFalse();
        }
    }

    // --- helpers -------------------------------------------------------------------

    private record Fixture(long facilityId, long personId) {
    }

    private Fixture fixture() {
        long facility = jdbc.queryForObject(
                "INSERT INTO facility (type, name) VALUES ('CLINIC', 'V2 clinic') RETURNING id", Long.class);
        long person = jdbc.queryForObject(
                "INSERT INTO person (full_name) VALUES ('V2 person') RETURNING id", Long.class);
        return new Fixture(facility, person);
    }

    private int grant(Fixture f, String type, String status, String specialty, String reason) {
        return jdbc.update(
                "INSERT INTO staff_role (person_id, clinic_id, staff_type, status, specialty, rejected_reason) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                f.personId, f.facilityId, type, status, specialty, reason);
    }

    private boolean column(String table, String column) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name = ? AND column_name = ?)",
                Boolean.class, table, column));
    }

    private boolean privilege(String table, String privilege) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_table_privilege('carepath_app', ?, ?)", Boolean.class, table, privilege));
    }

    private static String uniqueEmail() {
        return "u-" + UUID.randomUUID() + "@example.test";
    }
}
