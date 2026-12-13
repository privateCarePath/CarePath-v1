package eg.wmsolutions.hospital.adt;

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

@Entity
@Table(name = "admissions")
public class Admission extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_no", nullable = false, length = 20)
    private String admissionNo;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "bed_id", nullable = false)
    private UUID bedId;

    @Column(name = "attending_doctor", nullable = false, length = 200)
    private String attendingDoctor;

    @Column(nullable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "payer_type", nullable = false, length = 16)
    private PayerType payerType;

    @Column(name = "contract_name", length = 200)
    private String contractName;

    @Column(name = "contract_id")
    private UUID contractId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AdmissionStatus status;

    @Column(name = "admitted_at", nullable = false)
    private Instant admittedAt;

    @Column(name = "admitted_by", nullable = false)
    private UUID admittedBy;

    @Column(name = "request_id")
    private UUID requestId;

    @Column(name = "request_key", length = 64)
    private String requestKey;

    @Column(name = "cancel_reason", length = 500)
    private String cancelReason;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Version
    private long version;

    protected Admission() {
    }

    public Admission(UUID hospitalId, String admissionNo, UUID patientId, UUID bedId, String attendingDoctor, String reason,
                     PayerType payerType, String contractName, UUID admittedBy, UUID requestId, String requestKey) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionNo = admissionNo;
        this.patientId = patientId;
        this.bedId = bedId;
        this.attendingDoctor = attendingDoctor;
        this.reason = reason;
        this.payerType = payerType;
        this.contractName = contractName;
        this.status = AdmissionStatus.ACTIVE;
        this.admittedAt = Instant.now();
        this.admittedBy = admittedBy;
        this.requestId = requestId;
        this.requestKey = requestKey;
    }

    /** CONTRACT admissions point to the contract; its name is copied for display on old bills. */
    public void assignContract(UUID contractId, String contractName) {
        this.contractId = contractId;
        this.contractName = contractName;
    }

    public UUID getContractId() {
        return contractId;
    }

    public boolean isActive() {
        return status == AdmissionStatus.ACTIVE;
    }

    public void moveTo(UUID newBedId) {
        this.bedId = newBedId;
    }

    public void discharge(Instant now) {
        this.status = AdmissionStatus.DISCHARGED;
        this.endedAt = now;
    }

    public void cancel(String reason, Instant now) {
        this.status = AdmissionStatus.CANCELLED;
        this.cancelReason = reason;
        this.endedAt = now;
    }

    public UUID getId() { return id; }
    public String getAdmissionNo() { return admissionNo; }
    public UUID getPatientId() { return patientId; }
    public UUID getBedId() { return bedId; }
    public String getAttendingDoctor() { return attendingDoctor; }
    public String getReason() { return reason; }
    public PayerType getPayerType() { return payerType; }
    public String getContractName() { return contractName; }
    public AdmissionStatus getStatus() { return status; }
    public Instant getAdmittedAt() { return admittedAt; }
    public Instant getEndedAt() { return endedAt; }
}
