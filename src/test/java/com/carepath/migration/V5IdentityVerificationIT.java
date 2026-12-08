package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.domain.IdentityVerification;
import com.carepath.domain.VerificationOutcome;
import com.carepath.repository.IdentityVerificationRepository;
import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V5 (D17): one insert-only row per check of a physical ID card. The row carries
 * who checked, where and the outcome, never the number.
 */
class V5IdentityVerificationIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    IdentityVerificationRepository verifications;

    @Test
    void clinicRowNeedsFacilityAndStaffRole() {
        Fixture f = fixture();
        assertThatThrownBy(() -> insert(f.personId, "CLINIC", "VERIFIED", null, f.staffRoleId, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_identity_verification_clinic_actor");
        assertThatThrownBy(() -> insert(f.personId, "CLINIC", "VERIFIED", f.facilityId, null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_identity_verification_clinic_actor");
        assertThat(insert(f.personId, "CLINIC", "VERIFIED", f.facilityId, f.staffRoleId, null)).isEqualTo(1);
    }

    @Test
    void methodAndOutcomeAreClosedLists() {
        Fixture f = fixture();
        assertThatThrownBy(() -> insert(f.personId, "SMS", "VERIFIED", f.facilityId, f.staffRoleId, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_identity_verification_method");
        assertThatThrownBy(() -> insert(f.personId, "CLINIC", "PENDING", f.facilityId, f.staffRoleId, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_identity_verification_outcome");
    }

    @Test
    void photoRowNeedsNoStaff() {
        Fixture f = fixture();
        assertThat(insert(f.personId, "PHOTO", "VERIFIED", null, null, "chk_1")).isEqualTo(1);
    }

    @Test
    void appRoleIsSelectInsertOnly() {
        assertThat(privilege("SELECT")).isTrue();
        assertThat(privilege("INSERT")).isTrue();
        assertThat(privilege("UPDATE")).isFalse();
        assertThat(privilege("DELETE")).isFalse();
    }

    @Test
    void latestRowIsFoundFirst() {
        Fixture f = fixture();
        verifications.save(IdentityVerification.atClinic(f.personId, VerificationOutcome.VERIFIED, f.facilityId, f.staffRoleId));
        verifications.save(IdentityVerification.atClinic(f.personId, VerificationOutcome.MISMATCH, f.facilityId, f.staffRoleId));
        IdentityVerification last = verifications.save(
                IdentityVerification.atClinic(f.personId, VerificationOutcome.REVOKED, f.facilityId, f.staffRoleId));

        assertThat(verifications.findFirstByPersonIdOrderByCreatedAtDescIdDesc(f.personId))
                .get()
                .satisfies(row -> {
                    assertThat(row.getId()).isEqualTo(last.getId());
                    assertThat(row.getOutcome()).isEqualTo(VerificationOutcome.REVOKED);
                });
    }

    private int insert(long personId, String method, String outcome, Long facilityId, Long staffRoleId,
            String providerRef) {
        return jdbc.update(
                "INSERT INTO identity_verification (person_id, method, outcome, facility_id, staff_role_id, provider_ref) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                personId, method, outcome, facilityId, staffRoleId, providerRef);
    }

    private boolean privilege(String privilege) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_table_privilege('carepath_app', 'identity_verification', ?)", Boolean.class, privilege));
    }

    private record Fixture(long facilityId, long personId, long staffRoleId) {
    }

    private Fixture fixture() {
        long facilityId = jdbc.queryForObject(
                "INSERT INTO facility (name, type) VALUES (?, 'CLINIC') RETURNING id",
                Long.class, "Clinic " + UUID.randomUUID());
        long personId = jdbc.queryForObject(
                "INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
        long staffRoleId = jdbc.queryForObject(
                "INSERT INTO staff_role (person_id, clinic_id, staff_type, status) "
                        + "VALUES (?, ?, 'RECEPTIONIST', 'ACTIVE') RETURNING id",
                Long.class, personId, facilityId);
        return new Fixture(facilityId, personId, staffRoleId);
    }
}
