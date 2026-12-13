package eg.wmsolutions.hospital.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PermissionServiceTest {
    private final UUID hospital = UUID.randomUUID();

    private PermissionService serviceWith(Map<Department, Map<Screen, Set<Action>>> matrix, PermissionRepository repo) {
        when(repo.load(hospital)).thenReturn(matrix);
        return new PermissionService(repo);
    }

    @Test
    void grantsOnlyWhatTheMatrixSays() {
        Map<Department, Map<Screen, Set<Action>>> m = new EnumMap<>(Department.class);
        m.put(Department.NURSE, Map.of(Screen.NURSING, EnumSet.of(Action.VIEW, Action.EDIT)));
        PermissionService s = serviceWith(m, mock(PermissionRepository.class));

        assertThat(s.can(hospital, Department.NURSE, Screen.NURSING, Action.EDIT)).isTrue();
        assertThat(s.can(hospital, Department.NURSE, Screen.PAYMENTS, Action.VIEW)).isFalse();
        assertThat(s.can(hospital, Department.DOCTOR, Screen.NURSING, Action.VIEW)).isFalse();
    }

    @Test
    void cachesPerHospitalAndClearsOnChange() {
        PermissionRepository repo = mock(PermissionRepository.class);
        Map<Department, Map<Screen, Set<Action>>> m = new EnumMap<>(Department.class);
        m.put(Department.ADMIN, Map.of(Screen.USERS, EnumSet.allOf(Action.class)));
        PermissionService s = serviceWith(m, repo);

        s.can(hospital, Department.ADMIN, Screen.USERS, Action.VIEW);
        s.can(hospital, Department.ADMIN, Screen.USERS, Action.EDIT);
        verify(repo, times(1)).load(hospital);

        s.replace(hospital, Department.NURSE, Map.of(Screen.NUTRITION, EnumSet.of(Action.EDIT)));
        verify(repo).replace(eq(hospital), eq(Department.NURSE), any());
        s.can(hospital, Department.ADMIN, Screen.USERS, Action.VIEW);
        verify(repo, times(2)).load(hospital);
    }

    @Test
    void anyGrantAlsoGrantsView() {
        PermissionRepository repo = mock(PermissionRepository.class);
        PermissionService s = serviceWith(new EnumMap<>(Department.class), repo);
        s.replace(hospital, Department.NURSE, Map.of(Screen.NUTRITION, EnumSet.of(Action.EDIT)));
        verify(repo).replace(hospital, Department.NURSE, Map.of(Screen.NUTRITION, EnumSet.of(Action.EDIT, Action.VIEW)));
    }

    @Test
    void adminCannotLockEveryoneOut() {
        PermissionService s = serviceWith(new EnumMap<>(Department.class), mock(PermissionRepository.class));
        assertThatThrownBy(() -> s.replace(hospital, Department.ADMIN, Map.of(Screen.REPORTS, EnumSet.of(Action.VIEW))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
