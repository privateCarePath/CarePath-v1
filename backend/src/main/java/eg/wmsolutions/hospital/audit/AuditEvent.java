package eg.wmsolutions.hospital.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Who did what, when, from where. Never stores passwords, tokens or clinical content. */
@Entity
@Table(name = "audit_events")
public class AuditEvent {
    @Id
    private UUID id;

    @Column(name = "hospital_id")
    private UUID hospitalId;

    @Column(name = "user_id")
    private UUID userId;

    @Column(nullable = false, length = 64)
    private String action;

    @Column(name = "entity_type", length = 64)
    private String entityType;

    @Column(name = "entity_id", length = 64)
    private String entityId;

    @Column(length = 64)
    private String ip;

    @Column(nullable = false)
    private Instant at;

    protected AuditEvent() {
    }

    public AuditEvent(UUID hospitalId, UUID userId, String action, String entityType, String entityId, String ip) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.userId = userId;
        this.action = action;
        this.entityType = entityType;
        this.entityId = entityId;
        this.ip = ip;
        this.at = Instant.now();
    }

    public String getAction() { return action; }
    public UUID getUserId() { return userId; }
}
