package eg.wmsolutions.hospital.operations;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A signed operation report. Never edited: a correction is a new version and the old one stays. */
@Entity
@Table(name = "surgery_reports")
public class SurgeryReport extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "surgery_id", nullable = false)
    private UUID surgeryId;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(name = "pre_diagnosis", nullable = false, length = 300)
    private String preDiagnosis;

    @Column(name = "post_diagnosis", nullable = false, length = 300)
    private String postDiagnosis;

    @Column(nullable = false, length = 5000)
    private String steps;

    @Column(length = 2000)
    private String complications;

    @Column(name = "signed_by", nullable = false)
    private UUID signedBy;

    @Column(name = "signed_at", nullable = false)
    private Instant signedAt;

    protected SurgeryReport() {
    }

    public SurgeryReport(UUID hospitalId, UUID surgeryId, int versionNo, String preDiagnosis, String postDiagnosis, String steps,
                         String complications, UUID signedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.surgeryId = surgeryId;
        this.versionNo = versionNo;
        this.preDiagnosis = preDiagnosis;
        this.postDiagnosis = postDiagnosis;
        this.steps = steps;
        this.complications = complications;
        this.signedBy = signedBy;
        this.signedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getSurgeryId() { return surgeryId; }
    public int getVersionNo() { return versionNo; }
    public String getPreDiagnosis() { return preDiagnosis; }
    public String getPostDiagnosis() { return postDiagnosis; }
    public String getSteps() { return steps; }
    public String getComplications() { return complications; }
    public UUID getSignedBy() { return signedBy; }
    public Instant getSignedAt() { return signedAt; }
}
