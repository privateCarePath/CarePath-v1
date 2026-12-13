package com.carepath.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.carepath.domain.AppUser;
import com.carepath.domain.Department;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.DepartmentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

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
