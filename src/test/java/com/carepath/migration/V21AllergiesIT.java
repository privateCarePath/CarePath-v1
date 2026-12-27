package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** V21: allergies and what ended them, both append-only (ALG-4). An entry ends at most once (ALG-5). */
class V21AllergiesIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    private long clinic;
    private long patient;
    private long nurse;

    @BeforeEach
    void setUp() {
        clinic = clinic();
        patient = patient(clinic);
        nurse = jdbc.queryForObject("INSERT INTO app_user (facility_id, full_name, email, active) "
                + "VALUES (?, 'Hoda', ?, false) RETURNING id", Long.class, clinic, "n-" + UUID.randomUUID() + "@example.test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"allergy_entry", "allergy_entry_end"})
    void rowsCantBeChangedOrDeleted(String table) {
        end(allergy("Penicillin"), "Ruled out", null);

        assertThatThrownBy(() -> jdbc.update("UPDATE " + table + " SET created_at = now() WHERE facility_id = ?", clinic))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM " + table + " WHERE facility_id = ?", clinic))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThat(privilege(table, "SELECT")).isTrue();
        assertThat(privilege(table, "INSERT")).isTrue();
        assertThat(privilege(table, "UPDATE")).isFalse();
        assertThat(privilege(table, "DELETE")).isFalse();
    }

    @Test
    void anAllergyNeedsASubstance_andNoneKnownHasNone() {
        assertThat(entry(clinic, patient, "NONE_KNOWN", null, null, "NURSE")).isPositive();
        for (String missing : new String[] {null, "  "}) {
            assertRefused("ck_allergy_entry_substance", () -> entry(clinic, patient, "ALLERGY", missing, null, "NURSE"));
        }
        assertRefused("ck_allergy_entry_substance", () -> entry(clinic, patient, "NONE_KNOWN", "Dust", null, "NURSE"));
        assertRefused("ck_allergy_entry_substance", () -> entry(clinic, patient, "NONE_KNOWN", null, "Rash", "NURSE"));
        assertRefused("ck_allergy_entry_kind", () -> entry(clinic, patient, "ILLNESS", "Asthma", null, "NURSE"));
    }

    @Test
    void aRowNeedsADoctorOrANurse() {
        assertRefused("ck_allergy_entry_recorded_as",
                () -> entry(clinic, patient, "ALLERGY", "Dust", null, "RECEPTIONIST"));
    }

    @Test
    void anEntryEndsOnce() {
        long first = allergy("Penicilin");
        end(first, "Spelling", allergy("Penicillin"));

        assertThatThrownBy(() -> end(first, "Again", null)).isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("ux_allergy_entry_end_entry");
    }

    @Test
    void anEntryNeverReplacesItself() {
        long entry = allergy("Dust");
        assertRefused("ck_allergy_entry_end_replaced_by", () -> end(entry, "Spelling", entry));
    }

    @Test
    void anEndNeedsAReason() {
        long entry = allergy("Dust");
        assertRefused("ck_allergy_entry_end_reason", () -> end(entry, "  ", null));
    }

    @Test
    void anotherClinicsPatientOrEntry_isRefused() {
        long other = clinic();
        long theirs = patient(other);
        assertRefused("fk_allergy_entry_patient", () -> entry(clinic, theirs, "ALLERGY", "Dust", null, "NURSE"));

        long entry = entry(other, theirs, "ALLERGY", "Dust", null, "NURSE");
        assertRefused("fk_allergy_entry_end_entry", () -> end(entry, "Mistake", null));
        long ours = allergy("Dust");
        assertRefused("fk_allergy_entry_end_replaced_by", () -> end(ours, "Mistake", entry));
    }

    private static void assertRefused(String constraint, org.assertj.core.api.ThrowableAssert.ThrowingCallable insert) {
        assertThatThrownBy(insert).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    private long clinic() {
        return jdbc.queryForObject("INSERT INTO facility (name, type) VALUES (?, 'CLINIC') RETURNING id", Long.class,
                "Clinic " + UUID.randomUUID());
    }

    private long patient(long facility) {
        long person = jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
        return jdbc.queryForObject("INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name, "
                + "normalized_full_name, phone) VALUES (?, ?, 1, 'NATIONAL_ID', 'Mona Ali', 'mona ali', '01001234567') "
                + "RETURNING id", Long.class, facility, person);
    }

    private long allergy(String substance) {
        return entry(clinic, patient, "ALLERGY", substance, null, "NURSE");
    }

    private long entry(long facility, long patientId, String kind, String substance, String reaction, String as) {
        return jdbc.queryForObject("INSERT INTO allergy_entry (facility_id, patient_id, kind, substance, reaction, "
                + "recorded_by, recorded_as) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id", Long.class, facility, patientId,
                kind, substance, reaction, nurse, as);
    }

    private void end(long entry, String reason, Long replacedBy) {
        jdbc.update("INSERT INTO allergy_entry_end (facility_id, entry_id, ended_by, reason, replaced_by) "
                + "VALUES (?, ?, ?, ?, ?)", clinic, entry, nurse, reason, replacedBy);
    }

    private boolean privilege(String table, String privilege) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT has_table_privilege('carepath_app', ?, ?)", Boolean.class,
                table, privilege));
    }
}
