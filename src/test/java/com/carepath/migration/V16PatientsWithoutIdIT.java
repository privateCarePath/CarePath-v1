package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V16: patient files without an ID (EMG-1, 4). The database itself keeps a file with an ID complete, and
 * a file without one free of a person.
 */
class V16PatientsWithoutIdIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    private long clinic;
    private long person;

    @BeforeEach
    void setUp() {
        clinic = new StaffFixtures(jdbc).verifiedClinic();
        person = jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
    }

    @Test
    void aFileWithNothingKnown_isAccepted_andSoAreSeveral() {
        withoutId(clinic, 1, null);
        withoutId(clinic, 2, null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient WHERE facility_id = ? AND person_id IS NULL",
                Integer.class, clinic)).isEqualTo(2);
    }

    @Test
    void aFileWithoutAnId_hasNoPerson() {
        refused("ck_patient_person", "'NONE'", person, null, null, null, null);
    }

    @Test
    void aFileWithAnId_isComplete() {
        refused("ck_patient_person", "'NATIONAL_ID'", null, "Mona Ali", "01001234567", null, null);
        refused("ck_patient_with_id", "'NATIONAL_ID'", person, null, "01001234567", null, null);
        refused("ck_patient_with_id", "'NATIONAL_ID'", person, "Mona Ali", null, null, null);
        refused("ck_patient_with_id", "'NATIONAL_ID'", person, "Mona Ali", "01001234567", "blue jacket", null);
    }

    @Test
    void onlyAFileWithoutAnId_isLinked_andOnlyInItsOwnClinic() {
        long main = withId(clinic, 1, person);
        long other = jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Omar') RETURNING id", Long.class);
        refused("ck_patient_with_id", "'NATIONAL_ID'", other, "Omar Ali", "01001234567", null, main);
        long linked = withoutId(clinic, 3, main);
        assertThat(jdbc.queryForObject("SELECT main_patient_id FROM patient WHERE id = ?", Long.class, linked))
                .isEqualTo(main);
        long elsewhere = new StaffFixtures(jdbc).verifiedClinic();
        assertThatThrownBy(() -> withoutId(elsewhere, 1, main))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_patient_main");
    }

    @Test
    void aNameAlwaysHasItsSearchKey() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO patient (facility_id, file_no, identifier_type, full_name) "
                + "VALUES (?, 9, 'NONE', 'Mona Ali')", clinic))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_patient_name_key");
    }

    private void refused(String constraint, String type, Long personId, String name, String phone, String description,
                         Long main) {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO patient (facility_id, file_no, identifier_type, person_id, "
                        + "full_name, normalized_full_name, phone, description, main_patient_id) "
                        + "VALUES (?, 9, " + type + ", ?, ?, lower(?), ?, ?, ?)",
                clinic, personId, name, name, phone, description, main))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    private long withoutId(long facility, long fileNo, Long main) {
        return jdbc.queryForObject("INSERT INTO patient (facility_id, file_no, identifier_type, main_patient_id) "
                + "VALUES (?, ?, 'NONE', ?) RETURNING id", Long.class, facility, fileNo, main);
    }

    private long withId(long facility, long fileNo, long personId) {
        return jdbc.queryForObject("INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name, "
                + "normalized_full_name, phone) VALUES (?, ?, ?, 'NATIONAL_ID', 'Mona Ali', 'mona ali', '01001234567') "
                + "RETURNING id", Long.class, facility, personId, fileNo);
    }
}
