package eg.wmsolutions.hospital.common;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Per-hospital running numbers (file numbers, admission numbers). Atomic in the database, safe across instances. */
@Component
public class Counters {
    private final JdbcTemplate jdbc;

    public Counters(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long next(UUID hospitalId, String name) {
        Long value = jdbc.queryForObject(
                "insert into hospital_counters (hospital_id, name, value) values (?, ?, 1) "
                        + "on conflict (hospital_id, name) do update set value = hospital_counters.value + 1 returning value",
                Long.class, hospitalId, name);
        if (value == null) {
            throw new IllegalStateException("counter " + name);
        }
        return value;
    }
}
