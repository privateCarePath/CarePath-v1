package eg.wmsolutions.hospital.pharmacy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Units of each prescription on the ward: dispensed, minus sent back, minus doses given since the first dispensing
 * (one unit per dose). Never below zero.
 */
@Component
public class WardStock {
    private final JdbcTemplate jdbc;

    public WardStock(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<UUID, Integer> balances(List<UUID> prescriptionIds) {
        Map<UUID, Integer> out = new HashMap<>();
        if (prescriptionIds.isEmpty()) {
            return out;
        }
        String in = prescriptionIds.stream().map(x -> "?").collect(Collectors.joining(","));
        Object[] args = prescriptionIds.toArray();
        jdbc.query("select l.prescription_id, sum(l.dispensed_qty - l.returned_qty) from dispense_lines l join dispense_requests r on r.id = l.request_id "
                + "where r.status = 'DISPENSED' and l.prescription_id in (" + in + ") group by l.prescription_id",
                rs -> { out.put(rs.getObject(1, UUID.class), rs.getInt(2)); }, args);
        jdbc.query("select l.prescription_id, sum(x.quantity) from drug_returns x join dispense_lines l on l.id = x.line_id "
                + "where x.status = 'PENDING' and l.prescription_id in (" + in + ") group by l.prescription_id",
                rs -> { out.merge(rs.getObject(1, UUID.class), -rs.getInt(2), Integer::sum); }, args);
        jdbc.query("select d.prescription_id, count(*) from dose_records d join (select l.prescription_id pid, min(r.dispensed_at) first_at "
                + "from dispense_lines l join dispense_requests r on r.id = l.request_id where r.status = 'DISPENSED' and l.dispensed_qty > 0 "
                + "and l.prescription_id in (" + in + ") group by l.prescription_id) f on f.pid = d.prescription_id "
                + "where d.status = 'GIVEN' and d.recorded_at >= f.first_at group by d.prescription_id",
                rs -> { out.merge(rs.getObject(1, UUID.class), -rs.getInt(2), Integer::sum); }, args);
        out.replaceAll((k, v) -> Math.max(0, v));
        return out;
    }
}
