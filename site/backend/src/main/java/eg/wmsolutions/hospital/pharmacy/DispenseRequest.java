package eg.wmsolutions.hospital.pharmacy;

import eg.wmsolutions.hospital.common.ConflictException;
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

/** A ward's request for one patient's medicines; the pharmacy dispenses it once. */
@Entity
@Table(name = "dispense_requests")
public class DispenseRequest extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RequestStatus status;

    @Column(length = 300)
    private String note;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "dispensed_by")
    private UUID dispensedBy;

    @Column(name = "dispensed_at")
    private Instant dispensedAt;

    @Column(name = "request_key", length = 64)
    private String requestKey;

    @Version
    private long version;

    protected DispenseRequest() {
    }

    public DispenseRequest(UUID hospitalId, UUID admissionId, String note, UUID requestedBy, String requestKey) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.status = RequestStatus.NEW;
        this.note = note;
        this.requestedBy = requestedBy;
        this.requestedAt = Instant.now();
        this.requestKey = requestKey;
    }

    private void requireNew() {
        if (status != RequestStatus.NEW) {
            throw new ConflictException("REQUEST_CLOSED", "الطلب ده اتقفل قبل كده.");
        }
    }

    public void dispensed(UUID by, Instant now) {
        requireNew();
        status = RequestStatus.DISPENSED;
        dispensedBy = by;
        dispensedAt = now;
    }

    public void cancel() {
        requireNew();
        status = RequestStatus.CANCELLED;
    }

    public UUID getId() { return id; }
    public UUID getAdmissionId() { return admissionId; }
    public RequestStatus getStatus() { return status; }
    public String getNote() { return note; }
    public UUID getRequestedBy() { return requestedBy; }
    public Instant getRequestedAt() { return requestedAt; }
    public UUID getDispensedBy() { return dispensedBy; }
    public Instant getDispensedAt() { return dispensedAt; }
}
