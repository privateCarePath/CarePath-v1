package eg.wmsolutions.hospital.adt;

import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** An outpatient clinic (or a doctor) asks reception to admit a patient. Reception completes it on the admit screen. */
@Entity
@Table(name = "admission_requests")
public class AdmissionRequest extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "requested_department", nullable = false, length = 32)
    private Department requestedDepartment;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(name = "requesting_doctor", length = 200)
    private String requestingDoctor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AdmissionRequestStatus status;

    @Column(name = "admission_id")
    private UUID admissionId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Version
    private long version;

    protected AdmissionRequest() {
    }

    public AdmissionRequest(UUID hospitalId, UUID patientId, UUID requestedBy, Department requestedDepartment, String reason,
                            String requestingDoctor) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.patientId = patientId;
        this.requestedBy = requestedBy;
        this.requestedDepartment = requestedDepartment;
        this.reason = reason;
        this.requestingDoctor = requestingDoctor;
        this.status = AdmissionRequestStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public void markAdmitted(UUID admissionId, Instant now) {
        this.status = AdmissionRequestStatus.ADMITTED;
        this.admissionId = admissionId;
        this.closedAt = now;
    }

    public void cancel(Instant now) {
        this.status = AdmissionRequestStatus.CANCELLED;
        this.closedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getPatientId() { return patientId; }
    public Department getRequestedDepartment() { return requestedDepartment; }
    public String getReason() { return reason; }
    public String getRequestingDoctor() { return requestingDoctor; }
    public AdmissionRequestStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
