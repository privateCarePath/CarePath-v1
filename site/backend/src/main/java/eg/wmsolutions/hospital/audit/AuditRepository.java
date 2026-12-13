package eg.wmsolutions.hospital.audit;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditRepository extends JpaRepository<AuditEvent, UUID> {
    List<AuditEvent> findByUserIdOrderByAtDesc(UUID userId);
}
