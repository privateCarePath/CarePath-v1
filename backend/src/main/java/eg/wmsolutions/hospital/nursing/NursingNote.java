package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Shift note by a nurse. Append-only. */
@Entity
@Table(name = "nursing_notes")
public class NursingNote extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(nullable = false, length = 4000)
    private String note;

    @Column(name = "author_id", nullable = false)
    private UUID authorId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected NursingNote() {
    }

    public NursingNote(UUID hospitalId, UUID admissionId, String note, UUID authorId) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.note = note;
        this.authorId = authorId;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getNote() { return note; }
    public UUID getAuthorId() { return authorId; }
    public Instant getCreatedAt() { return createdAt; }
}
