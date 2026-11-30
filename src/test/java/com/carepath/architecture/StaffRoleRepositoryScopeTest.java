package com.carepath.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.carepath.domain.StaffRole;
import com.carepath.repository.StaffRoleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;

/**
 * TEN-R8 as a test. {@code staff_role} is not tenant-filtered (A2 reads it across
 * clinics by person), so the filter cannot keep one clinic's grants away from
 * another. Instead every method on {@link StaffRoleRepository}, inherited ones
 * included (R1), must take a {@code clinicId} or a {@code personId}, or be listed
 * below with the reason it is safe.
 */
class StaffRoleRepositoryScopeTest {

    /** Methods that name neither a clinic nor a person, each with the reason it is safe. */
    private static final Map<String, String> ALLOWLIST = Map.of(
            // A write: the grant carries its own clinic_id and person_id, and the
            // services set both from the verified principal or the new facility.
            "save", "writes one grant; clinic and person come from the entity");

    private static final Set<String> SCOPE_PARAMETERS = Set.of("clinicId", "personId");

    static List<String> violations(Class<?> repository) {
        List<String> violations = new ArrayList<>();
        for (Method method : repository.getMethods()) { // public, inherited included
            if (method.isDefault() || method.isSynthetic() || method.getDeclaringClass() == Object.class) {
                continue;
            }
            if (ALLOWLIST.containsKey(method.getName())) {
                continue;
            }
            boolean scoped = false;
            for (Parameter parameter : method.getParameters()) {
                Param param = parameter.getAnnotation(Param.class);
                String name = param != null ? param.value() : parameter.getName();
                scoped |= SCOPE_PARAMETERS.contains(name);
            }
            if (!scoped) {
                violations.add(repository.getSimpleName() + "#" + method.getName());
            }
        }
        return violations;
    }

    @Test
    void everyStaffRoleQueryNamesAClinicOrAPerson() {
        assertThat(StaffRoleRepository.class.getMethods()).as("the repository declares methods").isNotEmpty();
        assertThat(violations(StaffRoleRepository.class)).isEmpty();
    }

    @Test
    void staffRoleRepositoryInheritsNoUnscopedCrud() {
        // R1: extending JpaRepository would bring findAll()/count() across all clinics.
        assertThat(JpaRepository.class.isAssignableFrom(StaffRoleRepository.class)).isFalse();
    }

    /** Fixtures: never beans (nested test types are outside repository scanning). */
    interface InheritsCrudFixture extends JpaRepository<StaffRole, Long> {
    }

    interface UnscopedQueryFixture extends org.springframework.data.repository.Repository<StaffRole, Long> {
        List<StaffRole> findByStatus(@Param("status") String status);

        List<StaffRole> findByClinicId(@Param("clinicId") Long clinicId);
    }

    @Test
    void theRuleCatchesInheritedCrudAndUnscopedQueries() {
        assertThat(violations(InheritsCrudFixture.class)).contains("InheritsCrudFixture#findAll",
                "InheritsCrudFixture#count", "InheritsCrudFixture#findById");
        assertThat(violations(UnscopedQueryFixture.class)).containsExactly("UnscopedQueryFixture#findByStatus");
    }
}
