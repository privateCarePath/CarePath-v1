package eg.wmsolutions.hospital.clinical;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A doctor's round note. Append-only, like a paper chart: a correction is a new note. */
@Entity
@Table(name = "round_notes")
public class RoundNote extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "author_id", nullable = false)
    private UUID authorId;

    @Column(nullable = false, length = 4000)
    private String note;

    @Column(length = 2000)
    private String plan;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected RoundNote() {
    }

    public RoundNote(UUID hospitalId, UUID admissionId, UUID authorId, String note, String plan) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.authorId = authorId;
        this.note = note;
        this.plan = plan;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getAuthorId() { return authorId; }
    public String getNote() { return note; }
    public String getPlan() { return plan; }
    public Instant getCreatedAt() { return createdAt; }
}
