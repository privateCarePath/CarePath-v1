package com.carepath.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.domain.AppUser;
import com.carepath.domain.Department;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.patient.Patient;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.DepartmentRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.support.PatientFixtures;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.domain.DeleteSpecification;
import org.springframework.data.jpa.domain.UpdateSpecification;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The probe-entity isolation suite (inherited), plus the same guarantees for A1's
 * tenant-scoped staff entities: {@link AppUser} and {@link Department}.
 */
class TenantIsolationIT extends TenantIsolationTestBase {

    @Autowired
    private AppUserRepository users;
    @Autowired
    private DepartmentRepository departments;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PatientRepository patients;
    @Autowired
    private ArabicNameNormalizer names;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void appUsers_areVisibleOnlyToTheirOwnFacility() {
        long a = newFacility();
        long b = newFacility();
        long userA = saveUser(a);
        long userB = saveUser(b);

        try (var scope = TenantScope.bind(a)) {
            assertThat(users.findAll()).extracting(AppUser::getId).contains(userA).doesNotContain(userB);
            assertThat(users.findById(userB)).isEmpty();
            assertThat(users.findById(userA)).isPresent();
        }
        try (var scope = TenantScope.bind(b)) {
            assertThat(users.findById(userA)).isEmpty();
        }
    }

    @Test
    void appUser_withSpoofedFacilityId_isStampedWithTheBoundTenant() {
        long a = newFacility();
        long b = newFacility();
        long id;
        try (var scope = TenantScope.bind(a)) {
            AppUser user = user();
            user.setFacilityId(b); // spoof
            id = users.save(user).getId();
        }
        assertThat(jdbcTemplate.queryForObject("SELECT facility_id FROM app_user WHERE id = ?", Long.class, id))
                .isEqualTo(a);
    }

    /** Changes to many rows at once, which Spring Data 4 offers on every repository with specifications. */
    @Test
    void bulkUpdateAndDelete_touchOnlyTheBoundTenantsRows() {
        long a = newFacility();
        long b = newFacility();
        long patientA = patientFixtures().insert(a, 1, "Mona Ali", "01001234567", "F");
        long patientB = patientFixtures().insert(b, 1, "Hany Samir", "01001234568", "M");
        UpdateSpecification<Patient> rename = (root, update, criteria) -> {
            update.set(root.<String>get("fullName"), "Changed");
            return null;
        };

        assertThatThrownBy(() -> patients.update(rename)).isInstanceOf(TenantIsolationException.class);
        assertThatThrownBy(() -> patients.delete(DeleteSpecification.unrestricted()))
                .isInstanceOf(TenantIsolationException.class);
        try (var scope = TenantScope.bind(b)) {
            assertThat(transactions().<Long>execute(tx -> patients.update(rename))).isOne();
            assertThat(transactions().<Long>execute(tx -> patients.delete(DeleteSpecification.unrestricted()))).isOne();
        }

        assertThat(jdbcTemplate.queryForList("SELECT full_name FROM patient WHERE id IN (?, ?)", String.class,
                patientA, patientB)).containsExactly("Mona Ali");
    }

    private PatientFixtures patientFixtures() {
        return new PatientFixtures(null, null, jdbcTemplate, names, null);
    }

    private TransactionTemplate transactions() {
        return new TransactionTemplate(transactionManager);
    }

    @Test
    void departments_areVisibleOnlyToTheirOwnFacility() {
        long a = newFacility();
        long b = newFacility();
        long deptA;
        long deptB;
        try (var scope = TenantScope.bind(a)) {
            deptA = departments.save(department("Cardiology")).getId();
        }
        try (var scope = TenantScope.bind(b)) {
            deptB = departments.save(department("Cardiology")).getId();
        }
        try (var scope = TenantScope.bind(a)) {
            assertThat(departments.findAll()).extracting(Department::getId).contains(deptA).doesNotContain(deptB);
            assertThat(departments.findById(deptB)).isEmpty();
        }
    }

    private long newFacility() {
        return jdbcTemplate.queryForObject(
                "INSERT INTO facility (type, name) VALUES ('CLINIC', 'Isolation clinic') RETURNING id", Long.class);
    }

    private long saveUser(long facilityId) {
        try (var scope = TenantScope.bind(facilityId)) {
            return users.save(user()).getId();
        }
    }

    private static AppUser user() {
        AppUser user = new AppUser();
        user.setFullName("Staff Member");
        user.setEmail("staff-" + UUID.randomUUID() + "@example.test");
        user.setActive(false);
        return user;
    }

    private static Department department(String name) {
        Department department = new Department();
        department.setName(name);
        return department;
    }
}
