package eg.wmsolutions.hospital.identity;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PermissionRepository {
    private final JdbcTemplate jdbc;

    public PermissionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<Department, Map<Screen, Set<Action>>> load(UUID hospitalId) {
        Map<Department, Map<Screen, Set<Action>>> matrix = new EnumMap<>(Department.class);
        jdbc.query("select department_code, screen, action from department_permissions where hospital_id = ?",
                rs -> {
                    matrix.computeIfAbsent(Department.valueOf(rs.getString(1)), d -> new EnumMap<>(Screen.class))
                            .computeIfAbsent(Screen.valueOf(rs.getString(2)), s -> EnumSet.noneOf(Action.class))
                            .add(Action.valueOf(rs.getString(3)));
                }, hospitalId);
        return matrix;
    }

    /** New hospitals start from the default matrix (Flyway V2). */
    public void copyDefaults(UUID hospitalId) {
        jdbc.update("insert into department_permissions (hospital_id, department_code, screen, action) "
                + "select ?, department_code, screen, action from default_permissions", hospitalId);
    }

    @Transactional
    public void replace(UUID hospitalId, Department department, Map<Screen, Set<Action>> grants) {
        jdbc.update("delete from department_permissions where hospital_id = ? and department_code = ?", hospitalId, department.name());
        grants.forEach((screen, actions) -> actions.forEach(action -> jdbc.update(
                "insert into department_permissions (hospital_id, department_code, screen, action) values (?, ?, ?, ?)",
                hospitalId, department.name(), screen.name(), action.name())));
    }
}
