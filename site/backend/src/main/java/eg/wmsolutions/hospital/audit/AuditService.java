package eg.wmsolutions.hospital.audit;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {
    private final AuditRepository repository;

    public AuditService(AuditRepository repository) {
        this.repository = repository;
    }

    /** Joins the caller's transaction, so a failed login is still recorded (callers use noRollbackFor). */
    @Transactional(propagation = Propagation.REQUIRED)
    public void record(UUID hospitalId, UUID userId, String action, String entityType, String entityId, String ip) {
        repository.save(new AuditEvent(hospitalId, userId, action, entityType, entityId, ip));
    }
}
